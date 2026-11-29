package com.yagay.xhongguo.hooks

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import com.yagay.xhongguo.TimelinePreferences
import kotlin.math.ceil

/** Android ViewOverlay drawable, not a View: no measure/layout participation
 * and no click or touch target. */
internal class TimelineTextDrawable(d:Float,scaled:Float,a:TimelinePreferences.Appearance,
    private val onDrawn:()->Unit):Drawable() {
    private val density=d
    private val pad=ceil(d*.35f).toInt().coerceAtLeast(1)
    private val requestedSize=a.font*scaled
    private val probe="0123456789:/"
    private val ink=Rect()
    private val textPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.create(Typeface.MONOSPACE,when(a.weight){0->300;2->700;else->400},false)
        textSize=requestedSize
        color=when(a.color){1->Color.BLACK;2->0xffdddddd.toInt();3->0xffffe8a0.toInt();else->Color.WHITE}
        alpha=a.opacity*255/100
        setShadowLayer(d*.35f,0f,0f,if(a.color==1)Color.WHITE else Color.BLACK)
    }
    private val background=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Color.argb(a.background*255/100,0,0,0) }
    private var text=""
    private var drawn=false
    private fun inkBounds():Rect {
        textPaint.getTextBounds(probe,0,probe.length,ink)
        return ink
    }
    val labelHeight get()=inkBounds().height()+2*pad
    val fontPixels get()=textPaint.textSize
    /** Use a common compact maximum for feed/series and fit actual digits.
     * A 31px seek band is sufficient for a readable ~10dp digit label. */
    fun fit(maxHeight:Int):Boolean {
        textPaint.textSize=100f
        val ratio=inkBounds().height()/100f
        val size=TimelineTextMetrics.fit(requestedSize,density,ratio,maxHeight,pad)
        if(size==null) {
            textPaint.textSize=minOf(requestedSize,TimelineTextMetrics.MIN_DP*density)
            return false
        }
        textPaint.textSize=size
        // Integer raster bounds vary slightly with font hinting.
        repeat(5) {
            if(labelHeight<=maxHeight)return true
            textPaint.textSize-=.5f
        }
        return labelHeight<=maxHeight && textPaint.textSize>=TimelineTextMetrics.MIN_DP*density
    }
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
        val glyph=inkBounds()
        val y=bounds.exactCenterY()-(glyph.top+glyph.bottom)/2f
        canvas.drawText(text,x,y,textPaint)
        if(!drawn){drawn=true;onDrawn()}
    }
    override fun setAlpha(alpha:Int){textPaint.alpha=alpha;invalidateSelf()}
    override fun setColorFilter(filter:ColorFilter?){textPaint.colorFilter=filter;invalidateSelf()}
    @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
