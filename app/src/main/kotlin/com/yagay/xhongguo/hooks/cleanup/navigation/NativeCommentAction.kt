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
 * Resolve only the agency owned by the official selected holder in the
 * focused window. No decoder VID comparison or synthetic click. */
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
    private data class Binding(val event:Method,val manager:Field?,val data:Field?,val vid:Field?,val roots:List<Field>,val helper:Method?)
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
        val api=Class.forName(HELPER,false,loader)
        val helper=owner.declaredMethods.singleOrNull { it.parameterCount==0 && it.returnType==api &&
            !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !it.isSynthetic && !it.isBridge }
            ?.apply { isAccessible=true }
        if(match==null)require(helper!=null)
        val event=owner.declaredMethods.single {
            (match==null || it.name==match.event) &&
            !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !it.isSynthetic && !it.isBridge &&
                it.returnType==Void.TYPE && it.parameterTypes.toList()==listOf(Bundle::class.java,String::class.java)
        }.apply { isAccessible=true }
        return Binding(event,managerField,dataField,vid,roots,helper)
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
        val selected=NativeCommentSelection.current(activity) ?:run {
            LogUtil.info("竖屏评论: native selected-holder unavailable")
            return Result.MISSING
        }
        val decor=activity.window.peekDecorView() ?:return Result.MISSING
        val token=decor.windowToken ?:return Result.MISSING
        receivers.removeAll { it.get()==null }
        fun inWindow(root:android.view.View)=root.isAttachedToWindow &&
            root.rootView===decor.rootView && root.windowToken===token
        data class Candidate(val receiver:Any,val right:Boolean,val root:Boolean,val helper:Boolean,val model:Boolean)
        val seen=java.util.IdentityHashMap<Any,Boolean>()
        val candidates=(listOf(selected.right)+receivers.asReversed().mapNotNull { it.get() })
            .filter { seen.put(it,true)==null }.mapNotNull { receiver->
            runCatching {
                if(!b.event.declaringClass.isInstance(receiver))return@runCatching null
                val manager=b.manager?.get(receiver)
                val managed=manager?.let { NativeRightControls.rootFor(it) }
                val direct=b.roots.mapNotNull { it.get(receiver) as? android.view.View }
                val roots=(listOfNotNull(managed)+direct).distinct().filter(::inWindow)
                val sameRight=receiver===selected.right || manager===selected.right
                val sameRoot=roots.any { it===selected.root }
                val helper=b.helper?.invoke(receiver)
                val sameHelper=helper===selected.helper
                val model=b.data?.get(receiver)
                val agencyVid=if(model!=null)b.vid?.get(model) as? String else null
                if(!NativeCommentAgencyPolicy.accepts(sameRight,sameRoot,b.helper!=null,sameHelper,selected.vid,agencyVid))
                    return@runCatching null
                Candidate(receiver,sameRight,sameRoot,sameHelper,agencyVid==selected.vid)
            }.getOrNull()
        }
        // An exact selected right owner outranks a corroborated root; do not
        // use visibility, registration order, or SDK video ID as a tiebreaker.
        val exact=candidates.filter { it.right }
        val candidate=(if(exact.isNotEmpty())exact else candidates).singleOrNull()
        LogUtil.info("竖屏评论: selected-holder=true agencies="+receivers.size+
            " matched="+candidates.size+" exactRight="+exact.size+" unique="+(candidate!=null))
        if(candidate==null || !NativeCommentSelection.stillCurrent(activity,selected))return Result.MISSING
        return try {
            beforeDispatch(selected.vid)
            b.event.invoke(candidate.receiver,Bundle(),"show_comment_dialog")
            LogUtil.info("竖屏评论: native event sent selectedVid=true exactRight=${candidate.right} root=${candidate.root} helper=${candidate.helper} model=${candidate.model}")
            Result.SENT
        } catch(e:Throwable) {
            LogUtil.warn("原生评论事件调用失败: "+(e.cause ?: e).javaClass.simpleName)
            Result.FAILED
        }
    }
}
