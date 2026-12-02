package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.TimelinePreferences

import kotlin.math.abs
import kotlin.math.ceil

/** Pure geometry shared by every page and orientation. Coordinate space is
 * always the actual native seek View; never the whole Activity. */
internal object TimelineLayoutEngine {
    data class Padding(val left:Int,val top:Int,val right:Int,val bottom:Int)
    data class Box(val left:Int,val top:Int,val right:Int,val bottom:Int) {
        val width get()=right-left
        val height get()=bottom-top
        fun contains(other:Box)=other.left>=left && other.right<=right && other.top>=top && other.bottom<=bottom
    }
    /** A native seek view can be partly clipped by its parent; the visible
     * local band is authoritative, not the full measured touch height. */
    fun usableBand(width:Int,height:Int,clip:Box,minHeight:Int):Box? {
        if(width<=0 || height<=0 || minHeight<=0)return null
        val band=Box(maxOf(0,clip.left),maxOf(0,clip.top),minOf(width,clip.right),minOf(height,clip.bottom))
        return band.takeIf { it.width>0 && it.width>=width*.75f && it.height>=minHeight }
    }
    data class Plan(val box:Box,val padding:Padding,val side:String,val reserve:Int)
    fun validTrack(width:Int,p:Padding,length:Float):Boolean=width>0 && p.left>=0 && p.right>=0 &&
        length.isFinite() && length>=width*.5f && abs(length-(width-p.left-p.right).toFloat())<=3f
    fun fitInk(requestedPx:Float,density:Float,inkRatio:Float,bandPx:Int,padPx:Int):Float? {
        if(!requestedPx.isFinite() || !density.isFinite() || !inkRatio.isFinite() ||
            density<=0 || inkRatio<=0 || bandPx<=2*padPx)return null
        val size=minOf(requestedPx,10f*density,(bandPx-2*padPx-1f)/inkRatio)
        return size.takeIf { it>=6f*density && ceil(it*inkRatio).toInt()+2*padPx<=bandPx }
    }
    /** The same reservation policy is used by runtime and settings preview. */
    fun nativePlan(width:Int,height:Int,original:Padding,labelWidth:Int,labelHeight:Int,
                   density:Float,preference:Int,allowReserve:Boolean,clip:Box):Plan? =
        plan(width,height,original,labelWidth,labelHeight,ceil(6*density).toInt(),
            ceil(4*density).toInt(),preference,
            maxOf(ceil(width*.55f).toInt(),ceil(120*density).toInt()),allowReserve,clip)
    fun plan(width:Int,height:Int,original:Padding,labelWidth:Int,labelHeight:Int,margin:Int,gap:Int,
             preference:Int,minimumTrack:Int,allowReserve:Boolean,clip:Box=Box(0,0,width,height)):Plan? {
        if(width<=0 || height<=0 || labelWidth<=0 || labelHeight<=0 ||
            margin<0 || gap<0)return null
        val band=usableBand(width,height,clip,labelHeight) ?: return null
        val y=band.top+(band.height-labelHeight)/2
        val candidates=listOf(false,true).mapNotNull { left->
            val old=if(left)original.left else original.right
            // Reserve relative to the actual track endpoints in full View
            // coordinates, including any horizontal clipping.
            val x=if(left)band.left+margin else band.right-margin-labelWidth
            val label=Box(x,y,x+labelWidth,y+labelHeight)
            if(!band.contains(label))return@mapNotNull null
            val need=if(left)label.right+gap else width-label.left+gap
            val extra=(need-old).coerceAtLeast(0)
            if(!allowReserve && extra>0)return@mapNotNull null
            val p=if(left)original.copy(left=old+extra) else original.copy(right=old+extra)
            if(width-p.left-p.right<minimumTrack)return@mapNotNull null
            Plan(label,p,if(left)"left" else "right",extra)
        }
        // A continuous native track has two ends, not a free middle.
        // Prefer a side, or choose the smaller adjustment for centered preference.
        return candidates.minWithOrNull(compareBy<Plan> {
            when(TimelinePreferences.positionValue(preference)) {
                0->if(it.side=="left")0 else 1
                100->if(it.side=="right")0 else 1
                else->0
            }
        }.thenBy { it.reserve }.thenBy { if(it.side=="right")0 else 1 })
    }
}
