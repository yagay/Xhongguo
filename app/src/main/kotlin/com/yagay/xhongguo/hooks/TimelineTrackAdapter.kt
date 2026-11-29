package com.yagay.xhongguo.hooks

import android.view.View
import com.yagay.xhongguo.hooks.TimelineLayoutEngine.Padding

/** Own only horizontal padding that this feature wrote. The host's later
 * changes to either edge or vertical padding must never be overwritten. */
internal class TimelineTrackAdapter(val view:View) {
    private val originalRelative=view.isPaddingRelative
    val original=read(view)
    private var applied:Padding?=null
    fun owns():Boolean {
        val expected=applied ?: return read(view)==original
        return read(view)==expected && view.layoutDirection==View.LAYOUT_DIRECTION_LTR &&
            view.isPaddingRelative==originalRelative
    }
    fun apply(plan:TimelineLayoutEngine.Plan):Boolean {
        if(view.layoutDirection!=View.LAYOUT_DIRECTION_LTR || view.isLayoutRequested || !owns())return false
        if(plan.padding==original)return true
        applied=plan.padding
        try { write(plan.padding) }
        catch(e:Exception){ restore();throw e }
        return true
    }
    private fun write(p:Padding) {
        if(originalRelative)view.setPaddingRelative(p.left,p.top,p.right,p.bottom)
        else view.setPadding(p.left,p.top,p.right,p.bottom)
        view.requestLayout();view.invalidate()
    }
    fun verify(plan:TimelineLayoutEngine.Plan):Boolean {
        if(!owns() || view.isLayoutRequested || read(view)!=plan.padding)return false
        val length=NativeTimelineContract.measuredLength(view) ?: return false
        return TimelineLayoutEngine.validTrack(view.width,plan.padding,length)
    }
    fun restore():Boolean {
        val p=applied ?: return false
        val owned=read(view)==p && view.layoutDirection==View.LAYOUT_DIRECTION_LTR &&
            view.isPaddingRelative==originalRelative
        applied=null
        if(!owned)return false
        write(original)
        return true
    }
    companion object {
        fun read(v:View)=Padding(v.paddingLeft,v.paddingTop,v.paddingRight,v.paddingBottom)
    }
}
