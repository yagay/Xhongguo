package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method

/** Both native callbacks can fire for one gesture. Toggle once, block all phases. */
internal object VideoDoubleTapDispatch {
    private val gate=DoubleTapOnce()
    private val logged=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun consume(method:Method,event:MotionEvent?,toggle:Boolean,commentOwner:android.app.Activity?=null,comment:Boolean=false) {
        LogUtil.incr("videoDoubleTapConsumed")
        val route=method.declaringClass.name+"."+method.name
        val phase=event?.actionMasked ?: -1
        if(logged.add(route+":"+phase))LogUtil.info("视频双击: consumed route=$route phase=$phase toggle=$toggle")
        if((!toggle && !comment) || event==null || Looper.myLooper()!=Looper.getMainLooper())return
        // ACTION_DOWN of the second tap is the canonical event; onDoubleTap
        // may carry the first tap. Deduplicate by a bounded event-time window.
        if(method.name=="onDoubleTapEvent" && phase!=MotionEvent.ACTION_DOWN)return
        if(gate.accept(event.eventTime,android.view.ViewConfiguration.getDoubleTapTimeout().toLong())) {
            if(comment)commentOwner?.let { openComment(it) }
            else FeatureFaultGuard.run("video-double-tap-reveal") { ControlRevealController.requestToggle() }
        }
    }
    private var pending:java.lang.ref.WeakReference<android.app.Activity>?=null
    private var pendingAt=0L
    private var pendingKey=""
    private fun openComment(owner:android.app.Activity) {
        val key=if(LandscapePlaybackControls.isLandscape(owner))"double_tap_open_comment_landscape" else "double_tap_open_comment_portrait"
        if(owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus())return
        com.yagay.xhongguo.FeatureTrace.feature(key,com.yagay.xhongguo.FeatureTrace.Stage.TRIGGERED,"native double tap")
        val decor=owner.window.decorView
        val roots=NativeRightControls.managedRoots().filter { it.isAttachedToWindow && it.rootView===decor && it.isShown }.toMutableList()
        if(LandscapePlaybackControls.isLandscape(owner))roots.add(decor)
        val candidates=linkedSetOf<android.view.View>()
        for(root in roots)for(v in UiTraversalEngine.collect(root,1200)) {
            val labels=UiTraversalEngine.nodeLabels(v)
            if(labels.text !in setOf("评论","打开评论","评论区","全部评论") && labels.description !in setOf("评论","打开评论","评论区","全部评论"))continue
            var node:android.view.View?=v
            while(node!=null && node!==root) {
                if(node.hasOnClickListeners() && node.isEnabled) { candidates.add(node);break }
                node=node.parent as? android.view.View
            }
        }
        val button=candidates.singleOrNull()
        if(button==null) {
            com.yagay.xhongguo.FeatureTrace.feature(key,com.yagay.xhongguo.FeatureTrace.Stage.MISSING,"unique native comment action unavailable");return
        }
        pending=java.lang.ref.WeakReference(owner);pendingAt=android.os.SystemClock.elapsedRealtime();pendingKey=key
        // Invoke the official bound click callback, not a synthetic touch; works with a hidden button.
        if(!runCatching { button.callOnClick() }.getOrDefault(false)) {
            pending=null;com.yagay.xhongguo.FeatureTrace.feature(key,com.yagay.xhongguo.FeatureTrace.Stage.ERROR,"native comment callback failed")
        }
    }
    fun installCommentEvidence(loader:ClassLoader,registrar:NativeHookRegistrar) {
        runCatching {
            val helper=Class.forName("com.dragon.read.component.shortvideo.impl.rightview.comment.CommentDialogHelper",false,loader)
            val activity=helper.getDeclaredField("activity").apply { require(type==android.app.Activity::class.java);isAccessible=true }
            val callback=helper.getDeclaredMethod("onDialogShow",String::class.java).apply { require(returnType==Void.TYPE) }
            registrar.exact(callback,"double-tap-comment-dialog","xh_double_tap_comment_dialog") { chain ->
                val result=chain.proceed()
                FeatureFaultGuard.run("double-tap-comment-dialog") {
                    val current=pending?.get()
                    if(current!=null && android.os.SystemClock.elapsedRealtime()-pendingAt in 0L..3000L && activity.get(chain.thisObject)===current) {
                        com.yagay.xhongguo.FeatureTrace.feature(pendingKey,com.yagay.xhongguo.FeatureTrace.Stage.APPLIED,"official comment dialog shown")
                        pending=null
                    }
                }
                result
            }
        }.onFailure { LogUtil.warn("双击评论: 原生弹窗确认合同未匹配 "+it.javaClass.simpleName) }
    }
}
internal class DoubleTapOnce {
    private var last=Long.MIN_VALUE
    fun accept(eventTime:Long,window:Long):Boolean {
        if(last!=Long.MIN_VALUE && kotlin.math.abs(eventTime-last)<=window)return false
        last=eventTime
        return true
    }
}
