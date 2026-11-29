package com.yagay.xhongguo.hooks

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import com.yagay.xhongguo.TimelinePreferences
import kotlin.math.ceil

/** Android ViewOverlay drawable, not a View: no measure/layout participation
 * and no click or touch target. */
internal class TimelineTextDrawable(d:Float,scaled:Float,a:TimelinePreferences.Appearance,
    private val onDrawn:()->Unit):Drawable() {
    private val pad=ceil(d).toInt()
    private val requestedSize=a.font*scaled
    private val compactFloor=7.5f*scaled
    private val textPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.create(Typeface.MONOSPACE,when(a.weight){0->300;2->700;else->400},false)
        textSize=requestedSize
        color=when(a.color){1->Color.BLACK;2->0xffdddddd.toInt();3->0xffffe8a0.toInt();else->Color.WHITE}
        alpha=a.opacity*255/100
        setShadowLayer(d,0f,d*.5f,if(a.color==1)Color.WHITE else Color.BLACK)
    }
    private val background=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.argb(a.background*255/100,0,0,0) }
    private var text=""
    private var drawn=false
    val labelHeight get()=ceil(textPaint.fontMetrics.descent-textPaint.fontMetrics.ascent).toInt()+2*pad
    /** Fit the existing native touch band instead of letting a legacy 18sp
     * setting extend across the selector. Never alter the host's row height. */
    fun fit(maxHeight:Int):Boolean {
        val available=(maxHeight-2*pad).coerceAtLeast(0)
        textPaint.textSize=requestedSize
        val metrics=textPaint.fontMetrics
        val measured=metrics.descent-metrics.ascent
        if(measured>available && measured>0)textPaint.textSize=requestedSize*available/measured
        if(textPaint.textSize<compactFloor || labelHeight>maxHeight)return false
        return true
    }
    fun resetSize(){textPaint.textSize=requestedSize}
    fun width(duration:Long):Int {
        val value=PlaybackTimelineProvider.format(duration)
        return ceil(textPaint.measureText(value+" / "+value)).toInt()+2*pad
    }
    fun update(s:PlaybackTimelineProvider.Sample) {
        val next=PlaybackTimelineProvider.format(s.position)+" / "+PlaybackTimelineProvider.format(s.duration)
        if(next!=text) { text=next;invalidateSelf() }
    }
    fun resetEvidence(){drawn=false}
    override fun draw(canvas:Canvas) {
        if(text.isEmpty() || bounds.isEmpty)return
        if(background.alpha>0)canvas.drawRoundRect(bounds.left.toFloat(),bounds.top.toFloat(),bounds.right.toFloat(),
            bounds.bottom.toFloat(),pad.toFloat(),pad.toFloat(),background)
        val x=bounds.right-pad-textPaint.measureText(text)
        val y=bounds.top+pad-textPaint.fontMetrics.ascent
        canvas.drawText(text,x,y,textPaint)
        if(!drawn){drawn=true;onDrawn()}
    }
    override fun setAlpha(alpha:Int){textPaint.alpha=alpha;invalidateSelf()}
    override fun setColorFilter(filter:ColorFilter?){textPaint.colorFilter=filter;invalidateSelf()}
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
