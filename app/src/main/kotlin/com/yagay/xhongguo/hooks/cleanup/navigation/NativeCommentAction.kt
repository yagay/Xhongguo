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
 * The currently bound SaasVideoData and manager must agree with the active
 * playback session. No scan of displayed text and no synthetic click. */
internal object NativeCommentAction {
    private const val OWNER="com.dragon.read.component.shortvideo.impl.inject.view.RightViewAgencyProductDelegateImpl"
    private const val DATA="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
    private const val HELPER="com.dragon.read.component.shortvideo.impl.rightview.comment.ICommentDialogHelperApi"
    private const val ROUTE="native-comment-event"
    private data class Binding(val event:Method,val manager:Field,val data:Field,val vid:Field)
    private var binding:Binding?=null
    private val receivers=ArrayList<WeakReference<Any>>()
    enum class Result { SENT,MISSING,FAILED }
    private fun remember(value:Any?) {
        if(value==null || Looper.myLooper()!=Looper.getMainLooper())return
        receivers.removeAll { it.get()==null || it.get()===value }
        receivers.add(WeakReference(value))
        while(receivers.size>64)receivers.removeAt(0)
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        runCatching {
            val owner=Class.forName(OWNER,false,loader)
            val manager=Class.forName(NativeRightControls.TYPE,false,loader)
            val data=Class.forName(DATA,false,loader)
            val helper=Class.forName(HELPER,false,loader)
            val fields=ClassMemberIndex.fields(owner).filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
            val managerField=fields.single { it.type==manager }.apply { isAccessible=true }
            val dataField=fields.single { it.type==data }.apply { isAccessible=true }
            val vid=data.getField("vid").apply { require(type==String::class.java && !Modifier.isStatic(modifiers));isAccessible=true }
            require(owner.declaredMethods.any { it.parameterCount==0 && it.returnType==helper })
            val event=owner.declaredMethods.single {
                !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) && !it.isSynthetic && !it.isBridge &&
                    it.returnType==Void.TYPE && it.parameterTypes.toList()==listOf(Bundle::class.java,String::class.java)
            }.apply { isAccessible=true }
            val ctor=owner.declaredConstructors.filterNot { it.isSynthetic }.single()
            binding=Binding(event,managerField,dataField,vid)
            registrar.exact(ctor,ROUTE,"xh_comment_receiver_ctor") { chain->
                val result=chain.proceed()
                FeatureFaultGuard.run(ROUTE) { remember(chain.thisObject) }
                result
            }
            registrar.exact(event,ROUTE,"xh_comment_receiver_event") { chain->
                FeatureFaultGuard.run(ROUTE) { remember(chain.thisObject) }
                chain.proceed()
            }
            LogUtil.info("原生评论事件合同已注册: "+owner.name)
        }.onFailure { LogUtil.warn("原生评论事件合同未匹配: "+it.javaClass.simpleName) }
    }
    fun open(activity:Activity):Result {
        if(Looper.myLooper()!=Looper.getMainLooper() || !activity.hasWindowFocus() || activity.isDestroyed ||
            MessagePageBoundary.protected(activity))return Result.MISSING
        val b=binding ?:return Result.MISSING
        val engine=NativePlaybackSession.currentFor(activity) ?:return Result.MISSING
        val identity=NativePlaybackSession.identity(engine) ?:return Result.MISSING
        val vid=identity.videoId ?:return Result.MISSING
        val decor=activity.window.decorView
        receivers.removeAll { it.get()==null }
        val candidates=receivers.mapNotNull { it.get() }.filter { receiver->
            runCatching {
                val model=b.data.get(receiver) ?:return@runCatching false
                if(b.vid.get(model)!=vid)return@runCatching false
                val manager=b.manager.get(receiver) ?:return@runCatching false
                val root=NativeRightControls.rootFor(manager) ?:return@runCatching false
                root.isAttachedToWindow && root.rootView===decor.rootView &&
                    root.windowToken===decor.windowToken
            }.getOrDefault(false)
        }
        val receiver=candidates.singleOrNull() ?:return Result.MISSING
        if(NativePlaybackSession.currentFor(activity)!==engine ||
            !NativePlaybackSession.matches(engine,engine,vid,identity.generation))return Result.MISSING
        return runCatching {
            b.event.invoke(receiver,Bundle(),"show_comment_dialog")
            Result.SENT
        }.getOrElse {
            LogUtil.warn("原生评论事件调用失败: "+it.javaClass.simpleName)
            Result.FAILED
        }
    }
}
