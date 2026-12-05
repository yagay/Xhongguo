package com.yagay.xhongguo.hooks

import android.view.View

/** One binding per confirmed foreground playback. State transitions are
 * controller-owned; a draw never creates a session or mutates padding. */
internal class TimelineSession(val view:View,val engine:Any,
    val generation:Long,val videoId:String?,val page:NativeBusinessResolver.Page,
    val renderer:TimelineRenderer,val track:TimelineTrackAdapter) {
    enum class State { RESOLVED, PREPARING, VERIFIED, ACTIVE, BLOCKED, RESTORED }
    data class Geometry(val width:Int,val height:Int,val durationDigits:Int,
        val padding:TimelineLayoutEngine.Padding,val direction:Int,val clip:TimelineLayoutEngine.Box)
    var state=State.RESOLVED
    var geometry:Geometry?=null
    var plan:TimelineLayoutEngine.Plan?=null
    var text=""
    var drawable:android.graphics.drawable.Drawable?=null
    var requestedAt=0L
    var effectRecorded=false
    var fallbackOnly=false
    fun matches(engine:Any,s:PlaybackTimelineProvider.Sample,page:NativeBusinessResolver.Page)=
        this.engine===engine && generation==s.generation && videoId==s.videoId && this.page==page
}
