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
    /** Main video viewport only; landscape comments may reduce the usable
     * width. Dimensions are actual window and measure bounds, never video
     * aspect ratio or a fixed screen resolution. */
    fun fullPlaybackViewport(landscape:Boolean,width:Int,height:Int,windowWidth:Int,windowHeight:Int):Boolean {
        if(minOf(width,height,windowWidth,windowHeight)<=0)return false
        val w=width.toDouble()/windowWidth
        val h=height.toDouble()/windowHeight
        return w<=1.08 && h<=1.08 &&
            if(landscape)w>=0.55 && h>=0.75 else w>=0.80 && h>=0.55
    }
    data class Size(val width:Int,val height:Int)
    fun key(landscape:Boolean)=if(landscape)LANDSCAPE else PORTRAIT
    fun normalize(mode:Int)=mode.takeIf { it in ORIGINAL..CROP } ?: ORIGINAL
    fun size(mode:Int,viewportWidth:Int,viewportHeight:Int,videoWidth:Int,videoHeight:Int):Size? {
        if(minOf(viewportWidth,viewportHeight)<=0 || maxOf(viewportWidth,viewportHeight)>16384)return null
        // Stretch uses the viewport directly, even while the recovered surface still lacks source dimensions.
        if(mode==STRETCH)return Size(viewportWidth,viewportHeight)
        if(mode!=CROP || minOf(videoWidth,videoHeight)<=0)return null
        val scale=max(viewportWidth.toDouble()/videoWidth,viewportHeight.toDouble()/videoHeight)
        val w=ceil(videoWidth*scale);val h=ceil(videoHeight*scale)
        // Do not request giant surfaces for malformed aspect metadata.
        if(w>16384 || h>16384)return null
        return Size(w.toInt(),h.toInt())
    }
}
