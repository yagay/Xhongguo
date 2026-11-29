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
    data class Track(val origin:Float,val length:Float)
    fun owns()=Padding.read(view)==applied
    fun restore():Boolean {
        if(!owns())return false
        old.write(view);return true
    }
    fun verified(current:Rect):Boolean {
        if(!owns() || current!=bounds || view.isLayoutRequested)return false
        val next=track(view) ?: return false
        val delta=(reserve.left+reserve.right).toFloat()
        // Both getter values must match expected changes; reject cached or
        // semantically different getters and host size changes.
        return abs(original.length-next.length-delta)<=3f &&
            abs(next.origin-original.origin-reserve.left)<=3f &&
            next.origin>=-3f && next.origin+next.length<=view.width+3f
    }
    companion object {
        private const val SDK="com.dragon.read.component.seriessdk.ui.progressbarlayer.SSSeekBarFixed"
        fun track(v:View):Track? {
            if(v.layoutDirection!=View.LAYOUT_DIRECTION_LTR ||
                !NativeMetadataAccess.extendsType(v.javaClass,SDK))return null
            val origin=(ContractResolver.value(v,"getProgressOrigin","float") as? Number)?.toFloat() ?: return null
            val length=(ContractResolver.value(v,"getProgressLength","float") as? Number)?.toFloat() ?: return null
            return Track(origin,length).takeIf { origin.isFinite() && length.isFinite() && origin>=-3 &&
                length>=v.width*.5f && origin+length<=v.width+3f }
        }
        fun start(v:View,bounds:Rect,reserve:TimelineTextPosition.Reserve,now:Long):NativeTimelineInset? {
            val t=track(v) ?: return null
            val old=Padding.read(v)
            if(bounds.width()!=v.width || v.isLayoutRequested ||
                t.length-reserve.left-reserve.right<maxOf(v.width*.55f,120*v.resources.displayMetrics.density))return null
            val applied=old.copy(left=old.left+reserve.left,right=old.right+reserve.right)
            val instance=NativeTimelineInset(v,old,applied,t,Rect(bounds),reserve,now)
            try { applied.write(v) } catch(e:Exception) { runCatching { instance.restore() };throw e }
            return instance
        }
    }
}
