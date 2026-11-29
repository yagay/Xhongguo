package com.yagay.xhongguo.hooks

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import com.yagay.xhongguo.TimelinePreferences
import kotlin.math.ceil

/** The renderer owns no View, input, layout or playback state. */
internal class TimelineRenderer(density:Float,scaled:Float,appearance:TimelinePreferences.Appearance) {
    private val pad=ceil(density*.35f).toInt().coerceAtLeast(1)
    private val requested=appearance.font*scaled
    private val d=density
    private val ink=Rect()
    private val probe="0123456789:/"
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.create(Typeface.MONOSPACE,when(appearance.weight){0->300;2->700;else->400},false)
        color=when(appearance.color){1->Color.BLACK;2->0xffdddddd.toInt();3->0xffffe8a0.toInt();else->Color.WHITE}
        alpha=appearance.opacity*255/100
        setShadowLayer(d*.35f,0f,0f,if(appearance.color==1)Color.WHITE else Color.BLACK)
    }
    private val bg=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=Color.argb(appearance.background*255/100,0,0,0)
    }
    data class Size(val width:Int,val height:Int,val fontPx:Float)
    private fun bounds():Rect { paint.getTextBounds(probe,0,probe.length,ink);return ink }
    private val textInk=Rect()
    /** Reserve for the widest possible digit at every numeric position.
     * Android's monospace family can resolve to proportional fallback glyphs. */
    private fun reservedWidth(template:String):Int {
        val widestDigit=('0'..'9').maxOf { paint.measureText(it.toString()) }
        var sum=0f
        for(c in template)sum+=if(c in '0'..'9')widestDigit else paint.measureText(c.toString())
        // Full-run shaping and glyph overhang can differ from isolated advances.
        for(digit in '0'..'9') {
            val run=template.map { if(it in '0'..'9')digit else it }.joinToString("")
            sum=maxOf(sum,paint.measureText(run))
        }
        return ceil(sum+maxOf(2f,d*1.5f)).toInt()+2*pad
    }
    fun measure(band:Int,duration:Long):Size? {
        paint.textSize=100f
        val ratio=bounds().height()/100f
        val size=TimelineLayoutEngine.fitInk(requested,d,ratio,minOf(band,ceil(10.5f*d).toInt()),pad) ?: return null
        paint.textSize=size
        repeat(6) {
            val h=bounds().height()+pad*2
            if(h<=band && paint.textSize>=6f*d) {
                val max=PlaybackTimelineProvider.format(duration)
                return Size(reservedWidth(max+" / "+max),h,paint.textSize)
            }
            paint.textSize-=.5f
        }
        return null
    }
    fun text(s:PlaybackTimelineProvider.Sample)=PlaybackTimelineProvider.format(s.position)+" / "+PlaybackTimelineProvider.format(s.duration)
    fun draw(canvas:Canvas,box:TimelineLayoutEngine.Box,text:String):Boolean {
        if(text.isEmpty() || box.width<=2*pad || box.height<=0)return false
        val advance=paint.measureText(text)
        paint.getTextBounds(text,0,text.length,textInk)
        val left=minOf(0f,textInk.left.toFloat())
        val right=maxOf(advance,textInk.right.toFloat())
        val extent=right-left
        if(!extent.isFinite() || extent<=0f)return false
        // Never drop a valid time string because of subpixel rounding or a
        // fallback glyph. Fit the actual run inside the reserved label only;
        // do not mutate Paint size, padding, or the native track on each tick.
        val available=(box.width-2*pad).toFloat()
        val scale=minOf(1f,available/extent)
        val save=canvas.save()
        try {
            if(!canvas.clipRect(box.left,box.top,box.right,box.bottom))return false
            if(bg.alpha>0)canvas.drawRoundRect(box.left.toFloat(),box.top.toFloat(),box.right.toFloat(),
                box.bottom.toFloat(),pad.toFloat(),pad.toFloat(),bg)
            val glyph=bounds()
            val y=(box.top+box.bottom)/2f-(glyph.top+glyph.bottom)/2f
            canvas.translate(box.right-pad.toFloat(),0f)
            canvas.scale(scale,1f)
            canvas.drawText(text,-right,y,paint)
            return true
        }finally { canvas.restoreToCount(save) }
    }
}
