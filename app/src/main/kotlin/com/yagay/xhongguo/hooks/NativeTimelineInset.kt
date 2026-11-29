package com.yagay.xhongguo.hooks

import android.view.View
import android.graphics.Rect
import kotlin.math.abs

/** Only the APK-confirmed SDK's padding-based track contract is eligible.
 * Never change LayoutParams, alpha, callbacks or the native seek event. */
internal class NativeTimelineInset private constructor(val view:View,
    private val old:Padding,private val applied:Padding,private val original:Track,
    val bounds:Rect,val reserve:TimelineTextPosition.Reserve,val started:Long) {
    data class Padding(val left:Int,val top:Int,val right:Int,val bottom:Int,val relative:Boolean) {
        fun write(v:View) {
            if(relative)v.setPaddingRelative(left,top,right,bottom) else v.setPadding(left,top,right,bottom)
        }
        companion object { fun read(v:View)=Padding(v.paddingLeft,v.paddingTop,v.paddingRight,v.paddingBottom,v.isPaddingRelative) }
    }
    data class Track(val left:Int,val right:Int,val length:Float)
    fun owns()=Padding.read(view)==applied
    fun restore():Boolean {
        if(!owns())return false
        old.write(view);view.requestLayout();view.invalidate();return true
    }
    fun verified(current:Rect):Boolean {
        if(!owns() || current!=bounds || view.isLayoutRequested)return false
        val next=track(view) ?: return false
        return matchesInset(view.width,original,next,reserve.left,reserve.right)
    }
    companion object {
        private const val SDK="com.dragon.read.component.seriessdk.ui.progressbarlayer.SSSeekBarFixed"
        fun track(v:View):Track? {
            if(v.layoutDirection!=View.LAYOUT_DIRECTION_LTR ||
                !NativeMetadataAccess.extendsType(v.javaClass,SDK))return null
            // 74767 bytecode: onMeasure computes z=paddingLeft, A=width-paddingRight,
            // x=A-z. getProgressLength returns x; getProgressOrigin returns
            // a (the current progress percentage), NOT a spatial origin.
            val length=(ContractResolver.value(v,"getProgressLength","float") as? Number)?.toFloat() ?: return null
            val left=v.paddingLeft;val right=v.paddingRight
            return Track(left,right,length).takeIf { validTrack(v.width,it) }
        }
        fun validTrack(width:Int,t:Track)=width>0 && t.left>=0 && t.right>=0 &&
            t.length.isFinite() && t.length>=width*.5f &&
            abs(t.length-(width-t.left-t.right).toFloat())<=3f
        fun matchesInset(width:Int,before:Track,after:Track,left:Int,right:Int)=
            validTrack(width,before) && validTrack(width,after) &&
            after.left==before.left+left && after.right==before.right+right &&
            abs(before.length-after.length-left-right)<=3f
        fun start(v:View,bounds:Rect,reserve:TimelineTextPosition.Reserve,now:Long):NativeTimelineInset? {
            val t=track(v) ?: return null
            val old=Padding.read(v)
            if(bounds.width()!=v.width || v.isLayoutRequested ||
                t.length-reserve.left-reserve.right<maxOf(v.width*.55f,120*v.resources.displayMetrics.density))return null
            val applied=old.copy(left=old.left+reserve.left,right=old.right+reserve.right)
            val instance=NativeTimelineInset(v,old,applied,t,Rect(bounds),reserve,now)
            try { applied.write(v);v.requestLayout();v.invalidate() } catch(e:Exception) { runCatching { instance.restore() };throw e }
            return instance
        }
    }
}
