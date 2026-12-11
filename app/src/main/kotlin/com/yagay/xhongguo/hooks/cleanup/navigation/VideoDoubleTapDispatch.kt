package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.VideoGesturePolicy
import java.lang.reflect.Method

/** Both native callbacks can fire for one gesture. Toggle once, block all phases. */
internal object VideoDoubleTapDispatch {
    private val gates=WeakIdentityStore<android.app.Activity,OrientationDoubleTapGate>()
    private val logged=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val listenerLayouts=WeakIdentityStore<Any,java.lang.ref.WeakReference<android.view.View>>()
    private const val LAND_ACTIVITY="com.dragon.read.component.shortvideo.impl.fullscreen.ShortSeriesLandActivity"
    private const val LAND_HOLDER="com.dragon.read.component.shortvideo.impl.fullscreen."
    private const val HOLDER="androidx.recyclerview.widget.RecyclerView\$ViewHolder"
    data class Surface(val activity:android.app.Activity,val landscape:Boolean,val source:String)
    fun rememberLayout(listener:Any?,layout:android.view.View?) {
        if(listener!=null && layout!=null)listenerLayouts[listener]=java.lang.ref.WeakReference(layout)
    }
    private fun holderView(value:Any?):android.view.View? {
        if(value==null || !NativeMetadataAccess.extendsType(value.javaClass,HOLDER))return null
        return runCatching { value.javaClass.getField("itemView").get(value) as? android.view.View }.getOrNull()
    }
    private fun boundView(receiver:Any):android.view.View? {
        listenerLayouts[receiver]?.get()?.let { return it }
        if(receiver is android.view.View)return receiver
        // A verified callback owner holds one native gesture layout or a
        // RecyclerView holder. Read existing fields; never inflate a view.
        val fields=receiver.javaClass.declaredFields.filter { !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
            (NativeMetadataAccess.extendsType(it.type,NativeDoubleTapContract.GESTURE_LAYOUT) ||
                NativeMetadataAccess.extendsType(it.type,HOLDER)) }
        return fields.mapNotNull { field->
            runCatching { field.isAccessible=true;val value=field.get(receiver);(value as? android.view.View) ?: holderView(value) }.getOrNull()
        }.distinct().singleOrNull()
    }
    fun resolve(receiver:Any?,foreground:android.app.Activity?):Surface? {
        if(receiver==null || Looper.myLooper()!=Looper.getMainLooper())return null
        val view=boundView(receiver)
        val owner=if(view!=null) {
            if(!view.isAttachedToWindow)return null
            val a=MessagePageBoundary.activity(view.context) ?:return null
            if(view.rootView!==a.window.peekDecorView()?.rootView)return null
            a
        } else foreground ?:return null
        if(owner.isDestroyed || owner.isFinishing || !owner.hasWindowFocus() || owner.isInPictureInPictureMode ||
            MessagePageBoundary.protected(owner))return null
        val nativeLand=NativeMetadataAccess.extendsType(owner.javaClass,LAND_ACTIVITY)
        val callbackLand=receiver.javaClass.name.startsWith(LAND_HOLDER)
        // A dedicated fullscreen callback is valid only on its own native
        // player window; never apply it to a stale portrait activity.
        if(callbackLand && !nativeLand)return null
        val landscape=nativeLand || owner.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        return Surface(owner,landscape,if(view!=null)"native-bound-view" else "focused-activity")
    }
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
        val gate=gates.getOrPut(owner) { OrientationDoubleTapGate() }
        if(!gate.accept(landscape,event.eventTime,android.view.ViewConfiguration.getDoubleTapTimeout().toLong()))return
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
        pending=java.lang.ref.WeakReference(owner);pendingAt=android.os.SystemClock.elapsedRealtime();pendingKey=key
        val landscape=LandscapePlaybackControls.isLandscape(owner)
        val action=if(landscape)NativeLandscapeCommentAction.open(owner) else NativeCommentAction.open(owner)
        when(action) {
            NativeCommentAction.Result.SENT -> {
                FeatureTrace.feature(key,FeatureTrace.Stage.OBSERVED,if(landscape)"native landscape comment click dispatched; awaiting dialog" else "native show_comment_dialog dispatched; awaiting dialog")
                val at=pendingAt
                android.os.Handler(Looper.getMainLooper()).postDelayed({
                    if(pendingAt==at && pending?.get()===owner) {
                        pending=null
                        FeatureTrace.feature(key,FeatureTrace.Stage.MISSING,"native event sent but dialog was not confirmed")
                    }
                },3100L)
            }
            NativeCommentAction.Result.MISSING -> {
                pending=null
                FeatureTrace.feature(key,FeatureTrace.Stage.MISSING,if(landscape)"no verified selected landscape comment control" else "no unique native comment receiver for active VID/window")
            }
            NativeCommentAction.Result.FAILED -> {
                pending=null
                FeatureTrace.feature(key,FeatureTrace.Stage.ERROR,"native comment event failed")
            }
        }
    }
    fun installCommentEvidence(loader:ClassLoader,registrar:NativeHookRegistrar) {
        NativeCommentAction.install(loader,registrar)
        NativeLandscapeCommentAction.installSelectionObserver(loader,registrar)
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
/** Deduplicate overlapping callbacks within one orientation only. */
internal class OrientationDoubleTapGate {
    private val portrait=DoubleTapOnce()
    private val landscape=DoubleTapOnce()
    fun accept(isLandscape:Boolean,eventTime:Long,window:Long)=
        (if(isLandscape)landscape else portrait).accept(eventTime,window)
}
internal class DoubleTapOnce {
    private var last=Long.MIN_VALUE
    fun accept(eventTime:Long,window:Long):Boolean {
        if(last!=Long.MIN_VALUE && kotlin.math.abs(eventTime-last)<=window)return false
        last=eventTime
        return true
    }
}
