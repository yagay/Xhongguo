package com.yagay.xhongguo.hooks

import android.view.View
import java.util.WeakHashMap

/** Shared visibility ownership for migrated cleaners. No layout mutation,
 * no strong references to Activity or View. */
internal object ViewMutationRegistry {
    private data class Entry(var desired:Int,val owners:MutableSet<String>)
    private val entries=WeakHashMap<View,Entry>()
    private val mutating=ThreadLocal<Boolean>()
    private fun write(value:Int,apply:(Int)->Unit) {
        val prior=mutating.get()
        mutating.set(true)
        try { apply(value) } finally { if(prior==null) mutating.remove() else mutating.set(prior) }
    }
    fun owns(v:View):Boolean=android.os.Looper.myLooper()==android.os.Looper.getMainLooper() && entries[v]?.owners?.isNotEmpty()==true
    fun desired(v:View):Int?=if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())entries[v]?.desired else null
    fun hide(v:View,owner:String,apply:(Int)->Unit) {
        val e=entries.getOrPut(v) { Entry(v.visibility,mutableSetOf()) }
        e.owners.add(owner)
        write(View.GONE,apply)
    }
    fun release(v:View,owner:String,apply:(Int)->Unit) {
        val e=entries[v] ?: return
        if(!e.owners.remove(owner) || e.owners.isNotEmpty()) return
        entries.remove(v)
        if(v.visibility==View.GONE) write(e.desired,apply)
    }
    fun hostVisibility(v:View,desired:Int):Int? {
        if(mutating.get()==true || android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()) return null
        val e=entries[v] ?: return null
        e.desired=desired
        return if(desired==View.VISIBLE) View.GONE else desired
    }
}
