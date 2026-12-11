package com.yagay.xhongguo.hooks

/** A single-pointer double tap. The caller owns native-window and target validation. */
internal class LandscapeTapPolicy {
    private data class Tap(val time:Long,val x:Float,val y:Float,val target:Long)
    private var current:Tap?=null
    private var previous:Tap?=null
    private var previousUp:Long=0L

    fun down(now:Long,x:Float,y:Float,target:Long,slop:Float,minGap:Long,maxGap:Long):Boolean {
        val prior=previous
        previous=null
        current=null
        if(target==0L || !x.isFinite() || !y.isFinite())return false
        if(prior!=null && target==prior.target && now-previousUp in minGap..maxGap &&
            distance2(prior,x,y)<=slop*slop)return true
        current=Tap(now,x,y,target)
        return false
    }

    fun move(x:Float,y:Float,slop:Float) {
        current?.let { if(distance2(it,x,y)>slop*slop)current=null }
    }

    fun up(now:Long,x:Float,y:Float,slop:Float,maxTap:Long) {
        val tap=current
        current=null
        previous=tap?.takeIf { now-it.time in 0L..maxTap && distance2(it,x,y)<=slop*slop }
        previousUp=now
    }

    fun reset() {
        current=null
        previous=null
    }

    private fun distance2(t:Tap,x:Float,y:Float):Float {
        val dx=x-t.x
        val dy=y-t.y
        return dx*dx+dy*dy
    }
}
