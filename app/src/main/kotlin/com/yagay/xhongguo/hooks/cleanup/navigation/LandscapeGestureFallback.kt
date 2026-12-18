package com.yagay.xhongguo.hooks

import android.app.Activity
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.VideoGesturePolicy
import java.lang.ref.WeakReference

/** Window-scoped fallback for the actual landscape video region, not a global gesture listener.
 * Never steals the first tap or a swipe/long press. Blocks only a confirmed second tap. */
internal object LandscapeGestureFallback {
    enum class Decision { PASS, CANCEL_NATIVE, CONSUME }
    private class State {
        val policy=LandscapeTapPolicy()
        var renderer:WeakReference<View>?=null
        var token:WeakReference<android.os.IBinder>?=null
        var epoch=0L
        var videoId:String?=null
        var decoder:WeakReference<Any>?=null
        var consume=false
        var lastMiss:String?=null
    }
    private val states=WeakIdentityStore<Activity,State>()

    fun selectionChanged(activity:Activity,videoId:String?) {
        val state=states[activity] ?:return
        if(videoId==null || state.videoId!=videoId) {
            state.policy.reset()
            state.epoch++
        }
    }
    fun clear(activity:Activity) { states.remove(activity) }

    fun decide(activity:Activity,event:MotionEvent,mode:Int):Decision {
        val action=event.actionMasked
        val state=states[activity]
        if(state?.consume==true && action!=MotionEvent.ACTION_DOWN) {
            if(action==MotionEvent.ACTION_CANCEL || action==MotionEvent.ACTION_UP)state.consume=false
            return Decision.CONSUME
        }
        if(mode==VideoGesturePolicy.OFFICIAL || !LandscapePlaybackControls.isLandscape(activity) ||
            !activity.hasWindowFocus() || activity.isFinishing || activity.isDestroyed || activity.isInPictureInPictureMode)
            return Decision.PASS.also { clear(activity) }
        if(event.pointerCount!=1 || action==MotionEvent.ACTION_POINTER_DOWN || action==MotionEvent.ACTION_CANCEL) {
            state?.policy?.reset()
            return Decision.PASS
        }
        val configuration=ViewConfiguration.get(activity)
        val tapSlop=configuration.scaledTouchSlop.toFloat()
        when(action) {
            MotionEvent.ACTION_DOWN-> {
                val next=state ?:states.getOrPut(activity) { State() }
                next.consume=false
                val owner=activity.window.peekDecorView()
                if(mode==VideoGesturePolicy.PLAY_PAUSE && NativePlaybackSession.currentFor(activity)==null)
                    Hooks.reconcileLandscapeTap(activity,"touch")
                val live=if(mode==VideoGesturePolicy.PLAY_PAUSE)LandscapePlaybackTarget.read(activity) else null
                val renderer=live?.view ?: NativeHostContractResolver.activeRenderer(activity,mode==VideoGesturePolicy.PLAY_PAUSE)
                val token=owner?.windowToken
                val decoder=live?.engine ?:NativePlaybackSession.currentFor(activity)
                val videoId=live?.business ?:decoder?.let(NativePlaybackSession::videoId)
                if(owner==null || token==null || renderer==null || renderer.windowToken!==token ||
                    !isVideoPoint(owner,renderer,event.rawX,event.rawY)) {
                    next.policy.reset()
                    if(mode==VideoGesturePolicy.PLAY_PAUSE) {
                        val reason=if(renderer==null)"未找到有效画面" else "非视频安全区域或控件遮挡"
                        if(next.lastMiss!=reason)com.yagay.xhongguo.LogUtil.info("横屏双击 触摸未进入识别 $reason")
                        next.lastMiss=reason
                    }
                    FeatureTrace.featureBatched(VideoGesturePolicy.LANDSCAPE,FeatureTrace.Stage.OBSERVED,
                        if(renderer==null)"no verified landscape renderer" else "point outside safe video area or over a native control",
                        "landscape-window-double-tap")
                    return Decision.PASS
                }
                next.lastMiss=null
                if(next.renderer?.get()!==renderer || next.token?.get()!==token || next.videoId!=videoId || next.decoder?.get()!==decoder) {
                    next.decoder=decoder?.let { WeakReference(it) }
                    next.epoch++
                    next.renderer=WeakReference(renderer)
                    next.token=WeakReference(token)
                    next.videoId=videoId
                    next.policy.reset()
                }
                FeatureTrace.featureBatched(VideoGesturePolicy.LANDSCAPE,FeatureTrace.Stage.OBSERVED,
                    "verified landscape video touch","landscape-window-double-tap")
                if(next.policy.down(event.eventTime,event.rawX,event.rawY,next.epoch,
                    configuration.scaledDoubleTapSlop.toFloat(),40L,ViewConfiguration.getDoubleTapTimeout().toLong())) {
                    next.consume=true
                    return Decision.CANCEL_NATIVE
                }
            }
            MotionEvent.ACTION_MOVE->state?.policy?.move(event.rawX,event.rawY,tapSlop)
            MotionEvent.ACTION_UP->state?.policy?.up(event.eventTime,event.rawX,event.rawY,tapSlop,
                ViewConfiguration.getTapTimeout().toLong())
        }
        return Decision.PASS
    }

    private fun screenBounds(view:View):Rect? {
        if(!view.isShown || !view.isAttachedToWindow || view.alpha<=0f)return null
        val rect=Rect()
        if(!view.getLocalVisibleRect(rect) || rect.isEmpty)return null
        val at=IntArray(2)
        view.getLocationOnScreen(at)
        rect.offset(at[0],at[1])
        return rect
    }

    private fun isVideoPoint(decor:View,renderer:View,x:Float,y:Float):Boolean {
        if(!x.isFinite() || !y.isFinite())return false
        val video=screenBounds(renderer) ?:return false
        // Keep edge gestures and top/bottom chrome native even when controls are shown.
        val window=screenBounds(decor) ?:return false
        if(video.width()<window.width()*0.55f || video.height()<window.height()*0.55f)return false
        window.inset(window.width()/12,window.height()/7)
        val rx=x.toInt();val ry=y.toInt()
        if(!video.contains(rx,ry) || !window.contains(rx,ry))return false
        val track=HashSet<View>()
        var parent:View?=renderer
        while(parent!=null && track.size<48) {
            track.add(parent)
            if(parent===decor)break
            parent=parent.parent as? View
        }
        if(decor !in track)return false
        var budget=96
        fun containsControl(view:View):Boolean {
            if(--budget<0)return true
            if(view===renderer)return false
            if(view !in track) {
                if(screenBounds(view)?.contains(rx,ry)!=true)return false
                if(view.isEnabled && (view.isClickable || view.isLongClickable || view is android.widget.SeekBar))return true
            }
            if(view is ViewGroup)for(index in view.childCount-1 downTo 0)
                if(containsControl(view.getChildAt(index)))return true
            return false
        }
        return !containsControl(decor)
    }
}
