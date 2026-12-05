package com.yagay.xhongguo.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

internal class UiIcon(context: Context, private val kind: String, tint: Int, private val visualDp:Int?=null) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tint; style = Paint.Style.STROKE; strokeWidth = 1.8f
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size=minOf(width.toFloat(),height.toFloat(),visualDp?.let { it*resources.displayMetrics.density } ?: (minOf(width,height)*.75f))
        val s=size/24f
        canvas.save(); canvas.translate((width - 24*s)/2, (height - 24*s)/2); canvas.scale(s,s)
        when (kind) {
            "search" -> { canvas.drawCircle(10.5f,10.5f,6.5f,paint);canvas.drawLine(15.2f,15.2f,21f,21f,paint) }
            "close" -> { canvas.drawLine(5f,5f,19f,19f,paint);canvas.drawLine(19f,5f,5f,19f,paint) }
            "chevron-down", "chevron-up", "chevron-right" -> {
                canvas.drawPath(Path().apply {
                    when(kind) {
                        "chevron-up" -> { moveTo(5f,15f);lineTo(12f,8f);lineTo(19f,15f) }
                        "chevron-right" -> { moveTo(9f,5f);lineTo(16f,12f);lineTo(9f,19f) }
                        else -> { moveTo(5f,9f);lineTo(12f,16f);lineTo(19f,9f) }
                    }
                },paint)
            }
            "panel-top","panel-right","panel-bottom" -> {
                canvas.drawRoundRect(3f,3f,21f,21f,2f,2f,paint)
                when(kind) {
                    "panel-top" -> canvas.drawLine(3f,9f,21f,9f,paint)
                    "panel-right" -> canvas.drawLine(15f,3f,15f,21f,paint)
                    else -> canvas.drawLine(3f,15f,21f,15f,paint)
                }
            }
            "info" -> {
                canvas.drawCircle(12f,12f,9f,paint);canvas.drawLine(12f,11f,12f,17f,paint)
                canvas.drawCircle(12f,7.5f,.7f,paint)
            }
            "scan" -> canvas.drawPath(Path().apply {
                moveTo(9f,3f);lineTo(3f,3f);lineTo(3f,9f)
                moveTo(15f,3f);lineTo(21f,3f);lineTo(21f,9f)
                moveTo(21f,15f);lineTo(21f,21f);lineTo(15f,21f)
                moveTo(9f,21f);lineTo(3f,21f);lineTo(3f,15f)
            },paint)
            "eye-off" -> {
                canvas.drawPath(Path().apply { moveTo(3f,12f);quadTo(12f,1f,21f,12f);quadTo(12f,23f,3f,12f);close() },paint)
                canvas.drawLine(4f,4f,20f,20f,paint)
            }
            "copy" -> {
                canvas.drawRoundRect(7f,7f,21f,21f,2f,2f,paint)
                canvas.drawPath(Path().apply { moveTo(4f,16f);lineTo(3f,16f);lineTo(3f,3f);lineTo(16f,3f);lineTo(16f,4f) },paint)
            }
            "home" -> {
                canvas.drawPath(Path().apply { moveTo(3f,11f); lineTo(12f,3f); lineTo(21f,11f) },paint)
                canvas.drawPath(Path().apply { moveTo(5f,10f); lineTo(5f,21f); lineTo(10f,21f); lineTo(10f,15f); lineTo(14f,15f); lineTo(14f,21f); lineTo(19f,21f); lineTo(19f,10f) },paint)
            }
            "refresh" -> {
                canvas.drawArc(4f,4f,20f,20f,45f,285f,false,paint)
                canvas.drawPath(Path().apply { moveTo(14f,4f); lineTo(20f,4f); lineTo(20f,10f) },paint)
            }
            "file" -> {
                canvas.drawRoundRect(5f,3f,19f,21f,2f,2f,paint)
                for (y in listOf(9f,13f,17f)) canvas.drawLine(8f,y,16f,y,paint)
            }
            "link" -> {
                canvas.drawPath(Path().apply { moveTo(8f,16f); lineTo(16f,8f); moveTo(10f,8f); lineTo(16f,8f); lineTo(16f,14f) },paint)
                canvas.drawRoundRect(3f,3f,21f,21f,3f,3f,paint)
            }
            "tune" -> for ((y,x) in listOf(6f to 8f, 12f to 16f, 18f to 10f)) {
                canvas.drawLine(3f,y,x-3,y,paint); canvas.drawLine(x+3,y,21f,y,paint); canvas.drawCircle(x,y,2.5f,paint)
            }
            "layers" -> {
                canvas.drawRoundRect(3f,3f,18f,18f,3f,3f,paint)
                canvas.drawRoundRect(9f,9f,21f,21f,3f,3f,paint)
            }
            "audio" -> for ((x,y) in listOf(4f to 8f, 8f to 4f, 12f to 11f, 16f to 5f, 20f to 8f))
                canvas.drawLine(x,y,x,24f-y,paint)
            "play" -> {
                canvas.drawCircle(12f,12f,9f,paint)
                canvas.drawPath(Path().apply { moveTo(10f,7f); lineTo(17f,12f); lineTo(10f,17f); close() },paint)
            }
            "display" -> {
                canvas.drawRoundRect(3f,4f,21f,17f,2f,2f,paint)
                canvas.drawLine(12f,17f,12f,21f,paint); canvas.drawLine(7f,21f,17f,21f,paint)
            }
            "grid" -> for (x in listOf(3f,13f)) for (y in listOf(3f,13f))
                canvas.drawRoundRect(x,y,x+8f,y+8f,2f,2f,paint)
            "status" -> {
                canvas.drawRoundRect(3f,3f,21f,21f,3f,3f,paint)
                canvas.drawPath(Path().apply { moveTo(5f,13f); lineTo(9f,13f); lineTo(11f,8f); lineTo(14f,17f); lineTo(17f,12f); lineTo(19f,12f) },paint)
            }
            else -> {
                canvas.drawRoundRect(3f,8f,21f,20f,2f,2f,paint)
                canvas.drawRoundRect(8f,4f,16f,8f,1f,1f,paint)
                canvas.drawLine(3f,13f,21f,13f,paint); canvas.drawLine(10f,13f,14f,13f,paint)
            }
        }
        canvas.restore()
    }
}
