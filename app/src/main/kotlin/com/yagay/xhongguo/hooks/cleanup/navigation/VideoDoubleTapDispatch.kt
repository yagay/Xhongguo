package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.VideoGesturePolicy
import java.lang.reflect.Method

/** Both native callbacks can fire for one gesture. Toggle once, block all phases. */
internal object VideoDoubleTapDispatch {
    private val gate=DoubleTapOnce()
    private val logged=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun isLandscape(owner:android.app.Activity?)=owner!=null &&
        (LandscapePlaybackControls.isLandscape(owner) ||
            owner.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE)
    fun consume(method:Method,event:MotionEvent?,mode:Int,owner:android.app.Activity?,landscape:Boolean) {
        LogUtil.incr("videoDoubleTapConsumed")
        val key=VideoGesturePolicy.key(landscape)
        val route=method.declaringClass.name+"."+method.name
        val phase=event?.actionMasked ?: -1
        if(logged.add(route+":"+phase+":"+mode+":"+landscape))LogUtil.info("视频双击: consumed route=$route phase=$phase mode="+VideoGesturePolicy.labels[VideoGesturePolicy.normalize(mode)]+" landscape=$landscape")
        if(mode==VideoGesturePolicy.DISABLED) {
            FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"native double tap suppressed")
            return
        }
        if(event==null || owner==null || owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus() ||
            Looper.myLooper()!=Looper.getMainLooper())return
        // Native callbacks can report the first tap and the second ACTION_DOWN.
        // Consume both phases but dispatch at most one module action.
        if(method.name=="onDoubleTapEvent" && phase!=MotionEvent.ACTION_DOWN)return
        if(!gate.accept(event.eventTime,android.view.ViewConfiguration.getDoubleTapTimeout().toLong()))return
        FeatureTrace.featureBatched(key,FeatureTrace.Stage.TRIGGERED,"native double tap mode=$mode")
        FeatureFaultGuard.run("video-double-tap-action") {
            when(mode) {
                VideoGesturePolicy.TOGGLE -> {
                    val before=ControlRevealController.revision()
                    ControlRevealController.requestToggle()
                    if(ControlRevealController.revision()!=before)
                        FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"control reveal toggled")
                    else FeatureTrace.featureBatched(key,FeatureTrace.Stage.MISSING,"active playback controls unavailable")
                }
                VideoGesturePolicy.COMMENT -> openComment(owner,key)
                VideoGesturePolicy.PLAY_PAUSE -> togglePlayback(owner,key)
            }
        }
    }
    private fun togglePlayback(owner:android.app.Activity,key:String) {
        val engine=NativePlaybackSession.currentFor(owner)
        val state=NativePlaybackSession.state(engine)
        if(engine==null || state !in setOf(1,2)) {
            FeatureTrace.featureBatched(key,FeatureTrace.Stage.MISSING,"confirmed foreground playing/paused session unavailable")
            return
        }
        val play=state==2
        val before=NativePlaybackSession.identity(engine) ?: return
        if(!PlaybackTransport.user(engine,play,PlaybackTransport.Reason.GESTURE)) {
            FeatureTrace.featureBatched(key,FeatureTrace.Stage.BLOCKED,"native playback command declined")
            return
        }
        // Observe actual state, not just acceptance of the native invocation.
        val expected=if(play)1 else 2
        val ref=java.lang.ref.WeakReference(owner)
        val decoder=java.lang.ref.WeakReference(engine)
        val handler=android.os.Handler(Looper.getMainLooper())
        var confirmed=false
        for(delay in listOf(0L,150L,450L,1000L))handler.postDelayed({
            val current=ref.get()
            val target=decoder.get()
            if(!confirmed && current!=null && current.hasWindowFocus() && target!=null &&
                NativePlaybackSession.currentFor(current)===target &&
                NativePlaybackSession.matches(target,target,before.videoId,before.generation)) {
                if(NativePlaybackSession.state(target)==expected) {
                    confirmed=true
                    FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"native play/pause confirmed")
                } else if(delay==1000L)FeatureTrace.featureBatched(key,FeatureTrace.Stage.OBSERVED,"play/pause requested; confirmation pending")
            }
        },delay)
    }
    private var pending:java.lang.ref.WeakReference<android.app.Activity>?=null
    private var pendingAt=0L
    private var pendingKey=""
    private fun openComment(owner:android.app.Activity,key:String) {
        if(owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus())return
        com.yagay.xhongguo.FeatureTrace.feature(key,com.yagay.xhongguo.FeatureTrace.Stage.TRIGGERED,"native double tap")
        val decor=owner.window.decorView
        val roots=NativeRightControls.managedRoots().filter { it.isAttachedToWindow && it.rootView===decor && it.isShown }.toMutableList()
        if(isLandscape(owner))roots.add(decor)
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
