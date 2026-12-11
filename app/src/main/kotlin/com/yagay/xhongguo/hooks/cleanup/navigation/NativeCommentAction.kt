package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Bundle
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.ref.WeakReference

/** APK 74767: RightViewAgencyProductDelegateImpl receives (Bundle,String);
 * the show_comment_dialog constant is dispatched to the normal comment helper.
 * Select the most recently observed native agency in the focused window.
 * Playback metadata is a preference, not a prerequisite. No synthetic click. */
internal object NativeCommentAction {
    private const val OWNER="com.dragon.read.component.shortvideo.impl.inject.view.RightViewAgencyProductDelegateImpl"
    private const val DATA="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
    private const val HELPER="com.dragon.read.component.shortvideo.impl.rightview.comment.ICommentDialogHelperApi"
    const val ROUTE="native-comment-event"
    data class Match(val owner:String,val event:String) {
        fun encode()=owner+"|"+event
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|');return if(p.size==2 && p.all { it.isNotBlank() && it.length<=512 })Match(p[0],p[1]) else null
            }
        }
    }
    private data class Binding(val event:Method,val manager:Field?,val data:Field?,val vid:Field?,val roots:List<Field>)
    private var binding:Binding?=null
    private var registrar:NativeHookRegistrar?=null
    private var registered:Method?=null
    @Volatile private var discovered:Binding?=null
    private val receivers=ArrayList<WeakReference<Any>>()
    enum class Result { SENT,MISSING,FAILED }
    private fun remember(value:Any?) {
        if(value==null || Looper.myLooper()!=Looper.getMainLooper())return
        receivers.removeAll { it.get()==null || it.get()===value }
        receivers.add(WeakReference(value))
        while(receivers.size>64)receivers.removeAt(0)
    }
    private fun resolve(loader:ClassLoader,match:Match?):Binding {
        val owner=Class.forName(match?.owner ?: OWNER,false,loader)
        val manager=Class.forName(NativeRightControls.TYPE,false,loader)
        val data=Class.forName(DATA,false,loader)
        val fields=ClassMemberIndex.fields(owner).filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
        val managerField=fields.singleOrNull { it.type==manager }?.apply { isAccessible=true }
        val dataField=fields.singleOrNull { it.type==data }?.apply { isAccessible=true }
        val vid=runCatching { data.getField("vid").apply { require(type==String::class.java && !Modifier.isStatic(modifiers));isAccessible=true } }.getOrNull()
        val roots=fields.filter { android.view.View::class.java.isAssignableFrom(it.type) }.onEach { it.isAccessible=true }
        require(managerField!=null || roots.isNotEmpty())
        if(match==null) {
            val helper=Class.forName(HELPER,false,loader)
            require(owner.declaredMethods.any { it.parameterCount==0 && it.returnType==helper })
        }
        val event=owner.declaredMethods.single {
            (match==null || it.name==match.event) &&
            !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !it.isSynthetic && !it.isBridge &&
                it.returnType==Void.TYPE && it.parameterTypes.toList()==listOf(Bundle::class.java,String::class.java)
        }.apply { isAccessible=true }
        return Binding(event,managerField,dataField,vid,roots)
    }
    /** Older agencies are accepted only if the DEX method contains the
     * internal event constant and the live typed fields validate. */
    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        require(Match.decode(match.encode())==match)
        discovered=resolve(loader,match)
        android.os.Handler(Looper.getMainLooper()).post { if(binding==null)register(discovered) }
        true
    }.getOrDefault(false)
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        this.registrar=registrar
        val stable=runCatching { resolve(loader,null) }.getOrNull()
        register(stable ?: discovered)
    }
    private fun register(b:Binding?) {
        val r=registrar ?:return
        if(b==null || registered==b.event)return
        val owner=b.event.declaringClass
        runCatching {
            val constructors=owner.declaredConstructors.filterNot { it.isSynthetic }
            require(constructors.size in 1..4)
            var observed=false
            for((i,ctor) in constructors.withIndex()) {
                if(r.exact(ctor,ROUTE,"xh_comment_receiver_ctor_"+i) { chain->
                    val result=chain.proceed()
                    FeatureFaultGuard.run(ROUTE) { remember(chain.thisObject) }
                    result
                })observed=true
            }
            val eventBound=r.exact(b.event,ROUTE,"xh_comment_receiver_event") { chain->
                FeatureFaultGuard.run(ROUTE) { remember(chain.thisObject) }
                chain.proceed()
            }
            if(observed || eventBound) {
                binding=b;registered=b.event
                LogUtil.info("原生评论事件合同已注册: "+owner.name)
            }
        }.onFailure { LogUtil.warn("原生评论事件合同未匹配: "+it.javaClass.simpleName) }
    }
    fun open(activity:Activity,beforeDispatch:(String)->Unit):Result {
        if(Looper.myLooper()!=Looper.getMainLooper() || !activity.hasWindowFocus() || activity.isDestroyed ||
            MessagePageBoundary.protected(activity))return Result.MISSING
        val b=binding ?:run { LogUtil.info("双击评论: native binding unavailable");return Result.MISSING }
        val engine=NativePlaybackSession.currentFor(activity)
        val vid=engine?.let { NativePlaybackSession.identity(it)?.videoId }
        val decor=activity.window.decorView
        val token=decor.windowToken ?:return Result.MISSING
        receivers.removeAll { it.get()==null }
        fun inWindow(root:android.view.View)=root.isAttachedToWindow &&
            root.rootView===decor.rootView && root.windowToken===token
        data class Candidate(val receiver:Any,val vid:String?,val exact:Boolean,val visible:Boolean)
        val candidates=receivers.asReversed().mapNotNull { it.get() }.mapNotNull { receiver->
            runCatching {
                if(!b.event.declaringClass.isInstance(receiver))return@runCatching null
                val manager=b.manager?.get(receiver)
                val managed=manager?.let { NativeRightControls.rootFor(it) }
                val direct=b.roots.mapNotNull { it.get(receiver) as? android.view.View }
                val root=(listOfNotNull(managed)+direct).distinct().firstOrNull(::inWindow) ?:return@runCatching null
                val model=b.data?.get(receiver)
                val boundVid=if(model!=null)b.vid?.get(model) as? String else null
                Candidate(receiver,boundVid,vid!=null && boundVid==vid,root.isShown && root.width>0 && root.height>0)
            }.getOrNull()
        }.sortedWith(compareByDescending<Candidate> { it.exact }.thenByDescending { it.visible })
        LogUtil.info("双击评论: agencies=${receivers.size} windowCandidates=${candidates.size} playbackVidAvailable=${vid!=null} exactMatches=${candidates.count { it.exact }}")
        // Never fall through to a preloaded episode in the same Activity.
        val candidate=if(vid!=null)candidates.filter { it.exact }.singleOrNull()
            else candidates.filter { it.visible && !it.vid.isNullOrBlank() }.singleOrNull()
        val target=candidate?.vid?.takeIf { it.isNotBlank() } ?: return Result.MISSING
        if(!activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed)return Result.MISSING
        return try {
            beforeDispatch(target)
            b.event.invoke(candidate.receiver,Bundle(),"show_comment_dialog")
            LogUtil.info("双击评论: native event sent exactVid=${candidate.exact} visibleRoot=${candidate.visible}")
            Result.SENT
        } catch(e:Throwable) {
            LogUtil.warn("原生评论事件调用失败: "+(e.cause ?: e).javaClass.simpleName)
            Result.FAILED
        }
    }
}
