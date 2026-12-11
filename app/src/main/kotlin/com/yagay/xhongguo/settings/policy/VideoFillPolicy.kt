package com.yagay.xhongguo

import kotlin.math.ceil
import kotlin.math.max

/** User settings are not SDK mode numbers. Never change decoded size. */
internal object VideoFillPolicy {
    const val PORTRAIT="video_fill_portrait"
    const val LANDSCAPE="video_fill_landscape"
    const val ORIGINAL=0
    const val STRETCH=1
    const val CROP=2
    val keys=setOf(PORTRAIT,LANDSCAPE)
    val labels=arrayOf("原始比例","拉伸全屏","裁剪全屏")
    val portraitLabels=arrayOf("原始比例","拉伸全屏（不支持横屏全屏时）","裁剪全屏")
    enum class LandscapeSupport { SUPPORTED, UNSUPPORTED, UNKNOWN }
    /** Unknown is not evidence that the current video lacks native full-screen.
     * Landscape and the explicit crop mode retain their original behavior. */
    fun effectiveMode(landscape:Boolean,mode:Int,support:LandscapeSupport):Int =
        if(!landscape && mode==STRETCH && support!=LandscapeSupport.UNSUPPORTED)ORIGINAL else normalize(mode)
    fun modelSupport(vertical:Boolean,relatedMaterial:Boolean,detailVertical:Boolean?):LandscapeSupport =
        if(vertical || relatedMaterial && detailVertical!=false)LandscapeSupport.UNSUPPORTED
        else LandscapeSupport.UNKNOWN
    data class Size(val width:Int,val height:Int)
    fun key(landscape:Boolean)=if(landscape)LANDSCAPE else PORTRAIT
    fun normalize(mode:Int)=mode.takeIf { it in ORIGINAL..CROP } ?: ORIGINAL
    fun size(mode:Int,viewportWidth:Int,viewportHeight:Int,videoWidth:Int,videoHeight:Int):Size? {
        if(minOf(viewportWidth,viewportHeight,videoWidth,videoHeight)<=0)return null
        if(mode==STRETCH)return Size(viewportWidth,viewportHeight)
        if(mode!=CROP)return null
        val scale=max(viewportWidth.toDouble()/videoWidth,viewportHeight.toDouble()/videoHeight)
        val w=ceil(videoWidth*scale);val h=ceil(videoHeight*scale)
        // Do not request giant surfaces for malformed aspect metadata.
        if(w>16384 || h>16384)return null
        return Size(w.toInt(),h.toInt())
    }
}
