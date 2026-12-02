package com.yagay.xhongguo.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.yagay.xhongguo.TimelinePreferences
import com.yagay.xhongguo.hooks.PlaybackTimelineProvider
import com.yagay.xhongguo.hooks.TimelineLayoutEngine
import com.yagay.xhongguo.hooks.TimelineRenderer
import kotlin.math.ceil

/** Uses the actual time renderer and native reservation policy, with a synthetic
 * seek track and sample only. Never accesses or modifies the host player. */
internal class TimelinePreviewView(context:Context):View(context) {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var appearance=TimelinePreferences.read { _,default->default }
    private var playing=true
    private var trackVisible=true
    private var renderer:TimelineRenderer?=null
    private var metricsKey:Pair<Float,Float>?=null
    private val position=18_000L
    private val duration=156_000L
    init {
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_YES
        updateDescription()
    }
    fun update(value:TimelinePreferences.Appearance,playing:Boolean=true,trackVisible:Boolean=true) {
        if(appearance!=value) { appearance=value;renderer=null }
        this.playing=playing;this.trackVisible=trackVisible
        updateDescription();invalidate()
    }
    private fun updateDescription() {
        contentDescription="模拟原生进度条 · "+(if(playing)"播放中" else "已暂停")+" · "+
            if(TimelinePreferences.visible(appearance.timing,playing,trackVisible)) "00:18 / 02:36" else "时间未显示"
    }
    override fun onDraw(canvas:Canvas) {
        super.onDraw(canvas)
        val metrics=resources.displayMetrics
        val d=metrics.density
        val scale=metrics.scaledDensity
        val key=d to scale
        if(renderer==null || metricsKey!=key) {
            renderer=TimelineRenderer(d,scale,appearance);metricsKey=key
        }
        val actual=renderer ?: return
        val inset=ceil(10*d).toInt()
        val w=width-2*inset
        val h=ceil(12*d).toInt()
        if(w<=0 || height<h)return
        val top=(height-h)/2
        val p=TimelineLayoutEngine.Padding(ceil(3*d).toInt(),0,ceil(3*d).toInt(),0)
        val band=TimelineLayoutEngine.Box(0,0,w,h)
        val show=TimelinePreferences.visible(appearance.timing,playing,trackVisible)
        val size=if(show)actual.measure(h,duration) else null
        val plan=size?.let { TimelineLayoutEngine.nativePlan(w,h,p,it.width,it.height,d,appearance.horizontal,true,band) }
        val padding=plan?.padding ?: p
        val save=canvas.save()
        try {
            canvas.translate(inset.toFloat(),top.toFloat())
            if(!trackVisible)return
            val start=padding.left.toFloat()
            val end=(w-padding.right).toFloat()
            if(end<=start)return
            val y=h/2f
            val progress=start+(end-start)*(position.toFloat()/duration)
            paint.strokeCap=Paint.Cap.ROUND
            paint.strokeWidth=2*d
            paint.color=0xff72777e.toInt()
            canvas.drawLine(start,y,end,y,paint)
            paint.color=Color.WHITE
            canvas.drawLine(start,y,progress,y,paint)
            canvas.drawCircle(progress,y,2.5f*d,paint)
            if(plan!=null)actual.draw(canvas,plan.box,actual.text(
                PlaybackTimelineProvider.Sample(0L,null,position,duration,playing)))
        } finally { canvas.restoreToCount(save) }
    }
}
