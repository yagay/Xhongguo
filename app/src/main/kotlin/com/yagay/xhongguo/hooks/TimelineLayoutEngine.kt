package com.yagay.xhongguo.hooks

import kotlin.math.abs
import kotlin.math.ceil

/** Pure geometry shared by every page and orientation. Coordinate space is
 * always the actual native seek View; never the whole Activity. */
internal object TimelineLayoutEngine {
    data class Padding(val left:Int,val top:Int,val right:Int,val bottom:Int)
    data class Box(val left:Int,val top:Int,val right:Int,val bottom:Int) {
        val width get()=right-left
        val height get()=bottom-top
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
    fun plan(width:Int,height:Int,original:Padding,labelWidth:Int,labelHeight:Int,margin:Int,gap:Int,
             preference:Int,minimumTrack:Int,allowReserve:Boolean):Plan? {
        if(width<=0 || height<=0 || labelWidth<=0 || labelHeight<=0 ||
            labelHeight>height || margin<0 || gap<0)return null
        val need=margin+labelWidth+gap
        val y=(height-labelHeight)/2
        val candidates=listOf(false,true).mapNotNull { left->
            val old=if(left)original.left else original.right
            val extra=(need-old).coerceAtLeast(0)
            if(!allowReserve && extra>0)return@mapNotNull null
            val p=if(left)original.copy(left=old+extra) else original.copy(right=old+extra)
            if(width-p.left-p.right<minimumTrack)return@mapNotNull null
            val x=if(left)margin else width-margin-labelWidth
            if(x<0 || x+labelWidth>width)return@mapNotNull null
            Plan(Box(x,y,x+labelWidth,y+labelHeight),p,if(left)"left" else "right",extra)
        }
        // A continuous native track has two ends, not a free middle.
        // Prefer a side, or choose the smaller adjustment for centered preference.
        return candidates.minWithOrNull(compareBy<Plan> {
            when {
                preference<35->if(it.side=="left")0 else 1
                preference>65->if(it.side=="right")0 else 1
                else->0
            }
        }.thenBy { it.reserve }.thenBy { if(it.side=="right")0 else 1 })
    }
}
