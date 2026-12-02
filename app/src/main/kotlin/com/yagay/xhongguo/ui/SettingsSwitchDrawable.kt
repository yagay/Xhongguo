package com.yagay.xhongguo.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable

/** Framework Switch sets the thumb bounds to the track height. Drawing a rounded
 * rectangle in those bounds distorts the thumb. A true circle stays round even
 * when the framework or OEM supplies non-square bounds. */
internal object SettingsSwitchGeometry {
    fun thumbRadius(width:Float,height:Float,intrinsic:Float):Float =
        minOf(width,height,intrinsic).coerceAtLeast(0f)*.375f
}

internal class SettingsSwitchDrawable(
    private val widthPx:Int,private val heightPx:Int,private val thumb:Boolean,
    private val checkedColor:Int,private val uncheckedColor:Int,private val disabledColor:Int
):Drawable() {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private var opacity=255
    override fun getIntrinsicWidth()=widthPx
    override fun getIntrinsicHeight()=heightPx
    override fun isStateful()=true
    override fun onStateChange(stateSet:IntArray):Boolean {
        invalidateSelf()
        return true
    }
    override fun draw(canvas:Canvas) {
        val b=bounds
        if(b.isEmpty)return
        val enabled=state.contains(android.R.attr.state_enabled)
        val checked=state.contains(android.R.attr.state_checked)
        paint.color=if(!enabled)disabledColor else if(checked)checkedColor else uncheckedColor
        paint.alpha=opacity
        if(thumb) {
            val radius=SettingsSwitchGeometry.thumbRadius(b.width().toFloat(),b.height().toFloat(),heightPx.toFloat())
            canvas.drawCircle(b.exactCenterX(),b.exactCenterY(),radius,paint)
        } else {
            val half=minOf(heightPx,b.height(),b.width())/2f
            val center=b.exactCenterY()
            canvas.drawRoundRect(b.left.toFloat(),center-half,b.right.toFloat(),center+half,half,half,paint)
        }
    }
    override fun setAlpha(alpha:Int) { opacity=alpha.coerceIn(0,255);invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter;invalidateSelf() }
    @Deprecated("Deprecated in Android")
    override fun getOpacity()=PixelFormat.TRANSLUCENT
}
