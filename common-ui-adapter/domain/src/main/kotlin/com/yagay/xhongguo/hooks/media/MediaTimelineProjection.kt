package com.yagay.xhongguo.hooks

/** Publication-only state; SDK/session remains the playback authority. */
class MediaTimelineProjection {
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
        if(nativeDuration!=null && com.yagay.hook.PlaybackSample.durationValid(nativeDuration,1000L))duration=nativeDuration
        if(nativePosition!=null){
            val sample=com.yagay.hook.PlaybackSample.displayPosition(nativePosition,duration)
            if(sample>=0)position=sample
        }
        if(duration>0 && loaded!=null && loaded in 0..100)buffered=duration*loaded/100L
        if(nativeSpeed!=null && com.yagay.hook.PlaybackSample.speedValid(nativeSpeed))speed=nativeSpeed
    }
}
