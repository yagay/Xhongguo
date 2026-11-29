package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.View
import java.lang.ref.WeakReference
import kotlin.math.abs
import com.yagay.xhongguo.LogUtil

/** Bounded per-gesture measurement: RecyclerView consumed vertical pixels
 * correlated with Choreographer callbacks. Not actual display/decoder FPS.
 * No layout reads, input changes, or log writes inside the frame callback. */
internal object PagerMotionTrace {
    private val main=Handler(Looper.getMainLooper())
    private const val CAP=240
    private var view=WeakReference<View>(null)
    private var active=false
    private var state=0
    private var started=0L
    private var cumulative=0L
    private var previousPixels=0L
    private var lastFrame=0L
    private var count=0
    private val gaps=IntArray(CAP)
    private val moves=IntArray(CAP)
    private val states=IntArray(CAP)
    private val finish=Runnable { finishTrace("idle") }
    private val frame=object:Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos:Long) {
            if(!active)return
            if(view.get()?.isAttachedToWindow!=true || SystemClock.uptimeMillis()-started>6500L || count>=CAP) {
                finishTrace("bounded");return
            }
            if(lastFrame!=0L) {
                gaps[count]=((frameTimeNanos-lastFrame)/1_000_000L).coerceIn(0L,10000L).toInt()
                moves[count]=(cumulative-previousPixels).coerceIn(-100000L,100000L).toInt()
                states[count]=state
                count++
            }
            previousPixels=cumulative
            lastFrame=frameTimeNanos
            Choreographer.getInstance().postFrameCallback(this)
        }
    }
    fun state(v:View,next:Int) {
        if(next !in 0..2)return
        if(next==0) {
            if(active && view.get()===v) {
                state=0;main.removeCallbacks(finish);main.postDelayed(finish,48L)
            }
            return
        }
        if(active && view.get()!==v)finishTrace("pager-changed")
        main.removeCallbacks(finish)
        if(!active) {
            view=WeakReference(v);active=true;started=SystemClock.uptimeMillis()
            cumulative=0L;previousPixels=0L;lastFrame=0L;count=0
            Choreographer.getInstance().postFrameCallback(frame)
        }
        state=next
    }
    fun scrolled(v:View,dy:Int) {
        if(active && view.get()===v)cumulative+=dy.toLong()
    }
    private fun finishTrace(reason:String) {
        if(!active)return
        active=false
        main.removeCallbacks(finish)
        Choreographer.getInstance().removeFrameCallback(frame)
        val n=count
        val elapsed=SystemClock.uptimeMillis()-started
        val total=cumulative
        val g=gaps.copyOf(n);val m=moves.copyOf(n);val s=states.copyOf(n)
        val skipped=OfficialPlaybackProbe.drainSuppressed()
        view.clear()
        // Summarize after the gesture, not in the hot frame callback.
        main.post {
            val worst=g.maxOrNull() ?: 0
            val stalled=g.indices.count { g[it]>=24 && s[it]!=0 }
            val moving=m.indices.count { m[it]!=0 }
            val maxMove=m.maxOfOrNull { abs(it) } ?: 0
            val samples=g.indices.filter { g[it]>=24 && s[it]!=0 }.take(8)
                .joinToString(",") { g[it].toString()+"ms/"+m[it]+"px/s"+s[it] }
            LogUtil.info("滑动位移采样 reason=$reason elapsedMs=$elapsed callbacks=$n totalDy=$total moving=$moving maxGapMs=$worst activeGap24ms=$stalled maxStepPx=$maxMove skippedDeep=$skipped gaps=[$samples]")
        }
    }
}
