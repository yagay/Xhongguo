package com.yagay.xhongguo.hooks

/** Publication-only state; SDK/session remains the playback authority. */
internal class MediaTimelineProjection {
    var duration=-1L
        private set
    var position=-1L
        private set
    var buffered=-1L
        private set
    var speed=1f
        private set
    fun reset(resetSpeed:Boolean=false) {
        duration=-1L;position=-1L;buffered=-1L
        if(resetSpeed)speed=1f
    }
    fun accept(nativeDuration:Long?,nativePosition:Long?,loaded:Int?,nativeSpeed:Float?) {
        if(nativeDuration!=null && nativeDuration in 1000L..86_400_000L)duration=nativeDuration
        if(nativePosition!=null && nativePosition in 0L..86_405_000L &&
            (duration<=0 || nativePosition<=duration+5000L))
            position=if(duration>0)nativePosition.coerceAtMost(duration) else nativePosition
        if(duration>0 && loaded!=null && loaded in 0..100)buffered=duration*loaded/100L
        if(nativeSpeed!=null && nativeSpeed.isFinite() && nativeSpeed in .25f..4f)speed=nativeSpeed
    }
}
