package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.SharedPreferences
import android.view.MotionEvent

/** Stable integration facade. Implementation is native-draw V4, not a root overlay. */
internal object PlayerTimelineOverlay {
    fun active()=TimelineController.active()
    fun configure(prefs:SharedPreferences)=TimelineController.configure(prefs)
    fun resume(a:Activity)=TimelineController.resume(a)
    fun leave(a:Activity?)=TimelineController.leave(a)
    fun onPlaybackEvent(a:Activity?)=TimelineController.onPlaybackEvent(a)
    fun onUiScan(a:Activity?)=TimelineController.onUiScan(a)
    fun observeTouch(a:Activity?,event:MotionEvent?)=TimelineController.observeTouch(a,event)
    fun onViewAdded(v:android.view.View)=TimelineController.onViewAdded(v)
}
