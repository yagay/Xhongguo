package com.yagay.xhongguo.hooks

import android.text.SpannableStringBuilder
import android.text.SpannedString
import android.widget.TextView
import java.util.WeakHashMap

/** Local display text only. Host writes/recycling win; no modification of models. */
internal object PlaybackTextCleanup {
    private data class Edit(val original:CharSequence,val applied:String)
    private val edits=WeakHashMap<TextView,Edit>()
    fun active()=edits.isNotEmpty()
    fun original(v:TextView):CharSequence {
        val old=edits[v]
        if(old!=null && v.text.toString()==old.applied)return old.original
        if(old!=null)edits.remove(v)
        return v.text
    }
    fun apply(v:TextView,ranges:List<IntRange>) {
        val source=original(v)
        if(ranges.isEmpty())return
        val result=SpannableStringBuilder(source)
        for(r in ranges.sortedByDescending { it.first }) {
            if(r.first<0 || r.last>=result.length || r.isEmpty())return
            result.delete(r.first,r.last+1)
        }
        val text=result.toString().trimEnd()
        if(result.length>text.length)result.delete(text.length,result.length)
        if(v.text.toString()==result.toString())return
        edits[v]=Edit(SpannedString(source),result.toString())
        v.text=result
    }
    fun retain(keep:Set<TextView>) {
        for(v in edits.keys.toList())if(v !in keep)restore(v)
    }
    private fun restore(v:TextView) {
        val e=edits.remove(v) ?: return
        if(v.text.toString()==e.applied)v.text=e.original
    }
    fun restoreAll()=retain(emptySet())
}
