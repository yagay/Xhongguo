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
    fun measure(band:Int,duration:Long):Size? {
        paint.textSize=100f
        val ratio=bounds().height()/100f
        val size=TimelineLayoutEngine.fitInk(requested,d,ratio,minOf(band,ceil(10.5f*d).toInt()),pad) ?: return null
        paint.textSize=size
        repeat(6) {
            val h=bounds().height()+pad*2
            if(h<=band && paint.textSize>=6f*d) {
                val max=PlaybackTimelineProvider.format(duration)
                return Size(ceil(paint.measureText(max+" / "+max)).toInt()+2*pad,h,paint.textSize)
            }
            paint.textSize-=.5f
        }
        return null
    }
    fun text(s:PlaybackTimelineProvider.Sample)=PlaybackTimelineProvider.format(s.position)+" / "+PlaybackTimelineProvider.format(s.duration)
    fun draw(canvas:Canvas,box:TimelineLayoutEngine.Box,text:String):Boolean {
        if(text.isEmpty() || paint.measureText(text)+2*pad>box.width+.5f)return false
        val save=canvas.save()
        try {
            if(!canvas.clipRect(box.left,box.top,box.right,box.bottom))return false
            if(bg.alpha>0)canvas.drawRoundRect(box.left.toFloat(),box.top.toFloat(),box.right.toFloat(),
                box.bottom.toFloat(),pad.toFloat(),pad.toFloat(),bg)
            val glyph=bounds()
            val y=(box.top+box.bottom)/2f-(glyph.top+glyph.bottom)/2f
            canvas.drawText(text,box.right-pad-paint.measureText(text),y,paint)
            return true
        }finally { canvas.restoreToCount(save) }
    }
}
