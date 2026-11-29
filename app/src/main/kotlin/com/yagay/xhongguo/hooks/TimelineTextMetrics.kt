package com.yagay.xhongguo.hooks

import kotlin.math.ceil

/** Time labels contain only digits, colon, slash and spaces. Size their actual
 * ink, not the entire font's ascent/descent (which includes unused glyphs). */
internal object TimelineTextMetrics {
    const val COMMON_MAX_DP=10f
    const val MIN_DP=6f
    fun fit(requestedPx:Float,density:Float,inkPerPx:Float,bandPx:Int,padPx:Int):Float? {
        if(!requestedPx.isFinite() || !density.isFinite() || !inkPerPx.isFinite() ||
            density<=0 || inkPerPx<=0 || bandPx<=2*padPx)return null
        val budget=bandPx-2*padPx
        // One pixel of rounding slack for Paint.getTextBounds.
        val size=minOf(requestedPx,COMMON_MAX_DP*density,(budget-1f)/inkPerPx)
        if(size<MIN_DP*density)return null
        return size.takeIf { ceil(it*inkPerPx).toInt()+2*padPx<=bandPx }
    }
}
