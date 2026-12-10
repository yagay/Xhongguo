package com.yagay.xhongguo.hooks

import android.content.Context
import android.view.View
import android.widget.ImageView

/** Resource ID is recovered from the current APK native holder lookup.
 * Revalidate the resource and the live player holder; never match a label. */
internal object NativePauseIcon {
    const val ROUTE="native-pause-icon"
    @Volatile private var id=0
    fun accept(ctx:Context,value:Int):Boolean {
        if(value<=0)return false
        val valid=runCatching { ctx.resources.getResourceTypeName(value)=="id" }.getOrDefault(false)
        if(valid)id=value
        return valid
    }
    fun matches(v:View):Boolean {
        val current=id
        if(current==0 || v.id!=current || v !is ImageView)return false
        var root=v.parent as? View
        repeat(7) {
            val p=root ?:return false
            if(p===v.rootView)return false
            val video=p.findViewWithTag<View>("VIDEO_VIEW_TAG")
            if(video!=null && video!==v)return true
            root=p.parent as? View
        }
        return false
    }
}
