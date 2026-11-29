package com.yagay.xhongguo.hooks

/** Window-like display transform: native render size never follows the
 * mini viewport. Independent of Android and shared by resize/drag layouts. */
internal object FixedHostGeometry {
    data class Size(val width:Int,val height:Int)
    data class Transform(val scale:Float,val x:Float,val y:Float)
    fun size(width:Int,height:Int):Size? =
        if(width in 1..4096 && height in 1..4096 &&
            width.toLong()*height<=16_777_216L) Size(width,height) else null
    fun fit(source:Size,width:Int,height:Int):Transform? {
        if(width<=0 || height<=0) return null
        val scale=minOf(width.toFloat()/source.width,height.toFloat()/source.height)
        return Transform(scale,(width-source.width*scale)/2f,(height-source.height*scale)/2f)
    }
}
