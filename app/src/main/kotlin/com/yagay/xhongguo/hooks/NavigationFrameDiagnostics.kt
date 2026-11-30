package com.yagay.xhongguo.hooks

/** Pure navigation-frame sampling, separate from input and optional-work policy. */
internal class NavigationFrameDiagnostics {
    data class Result(val frames:Int,val gaps:Int,val longestMs:Long,val periodNs:Long,val missed:Int)
    var refreshPeriodNs=16_666_667L
        private set
    var active=false
        private set
    private var started=0L
    private var last=0L
    private var longest=0L
    private var gaps=0
    private var missed=0
    private var frames=0
    fun start(now:Long,hz:Float?) {
        refreshPeriodNs=if(hz!=null && hz in 24f..240f)(1_000_000_000.0/hz).toLong() else 16_666_667L
        started=now;last=0L;longest=0L;gaps=0;missed=0;frames=0;active=true
    }
    fun sample(frame:Long,now:Long):Result? {
        if(!active)return null
        if(last!=0L) {
            val delta=frame-last
            val ms=delta/1_000_000L
            longest=maxOf(longest,ms)
            if(ms>=24L)gaps++
            if(delta>refreshPeriodNs*3/2)missed++
        }
        last=frame;frames++
        if(now-started<1100L)return null
        active=false
        return Result(frames,gaps,longest,refreshPeriodNs,missed)
    }
}
