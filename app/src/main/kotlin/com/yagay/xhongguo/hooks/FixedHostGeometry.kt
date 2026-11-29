package com.yagay.xhongguo.hooks

/** Window-like display transform: native render size never follows the
 * mini viewport. Independent of Android and shared by resize/drag layouts. */
internal object FixedHostGeometry {
    data class Size(val width:Int,val height:Int)
    data class Transform(val scale:Float,val x:Float,val y:Float)
    fun aspect(source:Size?):Float =
        source?.takeIf { it.width>0 && it.height>0 }?.let { (it.width.toFloat()/it.height).coerceIn(0.35f,2.4f) } ?: (9f/16f)
    fun viewport(source:Size?,baseWidth:Int,maxWidth:Int,maxHeight:Int,mode:Int):Size {
        val ratio=if(mode==0) aspect(source) else 9f/16f
        val w=minOf(baseWidth,maxWidth,(maxHeight*ratio).toInt()).coerceAtLeast(1)
        return Size(w,kotlin.math.round(w/ratio).toInt().coerceIn(1,maxHeight.coerceAtLeast(1)))
    }
    fun size(width:Int,height:Int):Size? =
        if(width in 1..4096 && height in 1..4096 &&
            width.toLong()*height<=16_777_216L) Size(width,height) else null
    fun fit(source:Size,width:Int,height:Int,fill:Boolean=false):Transform? {
        if(width<=0 || height<=0) return null
        val sx=width.toFloat()/source.width
        val sy=height.toFloat()/source.height
        val scale=if(fill) maxOf(sx,sy) else minOf(sx,sy)
        return Transform(scale,(width-source.width*scale)/2f,(height-source.height*scale)/2f)
    }
}
