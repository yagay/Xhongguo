package com.yagay.xhongguo.hooks

import android.text.SpannableStringBuilder
import android.text.SpannedString
import android.widget.TextView

/** Native text is the baseline. Each feature owns only its original-coordinate
 * edits; a host rebind invalidates them all. Deletion wins over an overlapping
 * label replacement, and releasing one feature preserves the others. */
internal object PlaybackTextCleanup {
    private const val CLEANUP="player-control"
    private data class Edit(val original:CharSequence,var applied:String,
        val owners:MutableMap<String,List<TextReplacement>>)
    private val edits=WeakIdentityStore<TextView,Edit>()
    private fun current(v:TextView):Edit? {
        val old=edits[v] ?: return null
        if(v.text.toString()==old.applied)return old
        edits.remove(v)
        return null
    }
    fun active()=edits.snapshot().map { it.second }.any { CLEANUP in it.owners }
    fun original(v:TextView):CharSequence=current(v)?.original ?: v.text
    fun apply(v:TextView,ranges:List<IntRange>) {
        if(ranges.isEmpty())release(v,CLEANUP)
        else update(v,CLEANUP,ranges.map { TextReplacement(it,"") })
    }
    fun replace(v:TextView,owner:String,range:IntRange,text:String):Boolean=
        update(v,owner,listOf(TextReplacement(range,text)))
    private fun update(v:TextView,owner:String,changes:List<TextReplacement>):Boolean {
        val old=current(v) ?: Edit(SpannedString(v.text),v.text.toString(),linkedMapOf())
        if(changes.any { !TextReplacement.valid(it,old.original.length) })return false
        old.owners[owner]=changes
        edits[v]=old
        return render(v,old)
    }
    private fun render(v:TextView,e:Edit):Boolean {
        val result=SpannableStringBuilder(e.original)
        for(change in TextReplacement.combine(e.original.length,e.owners.values.flatten()))
            result.replace(change.range.first,change.range.last+1,change.text)
        if(CLEANUP in e.owners) {
            val len=result.toString().trimEnd().length
            if(result.length>len)result.delete(len,result.length)
        }
        val text=result.toString()
        e.applied=text
        if(v.text.toString()==text)return false
        ViewMutationRegistry.mutate { v.text=result }
        UiTraversalEngine.current()?.labelsChanged(v)
        return true
    }
    fun release(v:TextView,owner:String) {
        val e=current(v) ?: return
        if(e.owners.remove(owner)==null)return
        if(e.owners.isEmpty()) {
            edits.remove(v)
            if(v.text.toString()!=e.original.toString()) {
                ViewMutationRegistry.mutate { v.text=e.original }
                UiTraversalEngine.current()?.labelsChanged(v)
            }
        } else render(v,e)
    }
    fun retain(keep:Set<TextView>) {
        for(v in edits.keys().toList())if(v !in keep)release(v,CLEANUP)
    }
    fun retainWithin(keep:Set<TextView>,roots:List<android.view.View>) {
        for(v in edits.keys().toList())if(v !in keep && roots.any { UiTraversalEngine.contains(it,v) })release(v,CLEANUP)
    }
    fun restoreWithin(root:android.view.View)=retainWithin(emptySet(),listOf(root))
    fun restoreAll()=retain(emptySet())
}
internal data class TextReplacement(val range:IntRange,val text:String) {
    companion object {
        fun valid(change:TextReplacement,length:Int)=!change.range.isEmpty() &&
            change.range.first>=0 && change.range.last<length
        fun combine(length:Int,changes:List<TextReplacement>):List<TextReplacement> {
            val valid=changes.filter { valid(it,length) }
            val accepted=ArrayList<TextReplacement>()
            for(c in valid.filter { it.text.isEmpty() }.sortedBy { it.range.first }) {
                val previous=accepted.lastOrNull()
                if(previous!=null && c.range.first<=previous.range.last+1) {
                    accepted[accepted.lastIndex]=TextReplacement(previous.range.first..maxOf(previous.range.last,c.range.last),"")
                } else accepted.add(c)
            }
            for(c in valid.filter { it.text.isNotEmpty() }.sortedBy { it.range.first }) {
                if(accepted.none { it.range.first<=c.range.last && c.range.first<=it.range.last })
                    accepted.add(c)
            }
            return accepted.sortedByDescending { it.range.first }
        }
    }
}
