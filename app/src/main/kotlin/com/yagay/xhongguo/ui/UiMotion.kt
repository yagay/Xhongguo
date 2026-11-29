package com.yagay.xhongguo.ui

import android.animation.ValueAnimator
import android.view.View
import android.view.animation.PathInterpolator

/** Short, interruptible navigation motion. Keep the enclosing surface opaque.
 * No delayed swaps, whole-window fades, forced layers or layout transitions.
 * Android's animator scale remains authoritative. */
internal object UiMotion {
    enum class Route(val xDp:Int,val yDp:Int,val duration:Long) {
        TAB(0,8,180L),
        FORWARD(16,0,220L),
        BACK(-12,0,200L),
        SEARCH(0,8,180L),
        SCOPE(0,5,150L),
        GROUP(0,-6,160L)
    }
    fun reset(view:View) {
        view.animate().cancel()
        view.translationX=0f
        view.translationY=0f
    }
    fun enter(view:View,route:Route) {
        reset(view)
        if(!view.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled())return
        val density=view.resources.displayMetrics.density
        view.translationX=route.xDp*density
        view.translationY=route.yDp*density
        view.animate().translationX(0f).translationY(0f)
            .setDuration(route.duration).setInterpolator(PathInterpolator(.2f,0f,0f,1f))
            .start()
    }
}
