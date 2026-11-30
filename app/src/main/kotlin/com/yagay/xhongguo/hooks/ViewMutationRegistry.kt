package com.yagay.xhongguo.hooks

import android.view.View
import android.os.Looper
import java.util.WeakHashMap

/** A single host-requested visibility, independently owned module constraints.
 * Layout and text restoration remain with the feature that changed them. */
internal object ViewMutationRegistry {
    private data class Entry(var desired:Int,val owners:MutableMap<String,Int>)
    private val entries=WeakHashMap<View,Entry>()
    // Derived membership index is maintained only here, with the constraint.
    private val members=WeakOwnerIndex<View>()
    private val mutating=ThreadLocal<Boolean>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun isMutating()=mutating.get()==true
    private fun write(v:View,value:Int,apply:(Int)->Unit) {
        if(v.visibility==value)return
        mutate { apply(value) }
    }
    /** Scoped module-owned writes, including temporary non-hide UI leases. */
    fun <T> mutate(block:()->T):T {
        val prior=mutating.get()
        mutating.set(true)
        return try { block() } finally { if(prior==null)mutating.remove() else mutating.set(prior) }
    }
    private fun effective(e:Entry):Int=VisibilityConstraints.resolve(e.desired,e.owners.values)
    fun owns(v:View):Boolean=main() && entries[v]?.owners?.isNotEmpty()==true
    fun owns(v:View,owner:String):Boolean=main() && entries[v]?.owners?.containsKey(owner)==true
    fun desired(v:View):Int?=if(main())entries[v]?.desired else null
    fun active(owner:String):Boolean=main() && members.active(owner)
    fun snapshot(owner:String):List<View> = if(main())members.snapshot(owner) else emptyList()
    fun claim(v:View,owner:String,visibility:Int,desired:Int=v.visibility) {
        if(!main())return
        val e=entries.getOrPut(v) { Entry(desired,linkedMapOf()) }
        e.owners[owner]=visibility
        members.add(owner,v)
    }
    fun hide(v:View,owner:String,apply:(Int)->Unit)=hide(v,owner,View.GONE,v.visibility,apply)
    fun hide(v:View,owner:String,visibility:Int,desired:Int,apply:(Int)->Unit) {
        // Never mutate an Android View outside its owning main thread.
        if(!main())return
        claim(v,owner,visibility,desired)
        entries[v]?.let { write(v,effective(it),apply) }
    }
    fun release(v:View,owner:String,apply:(Int)->Unit):Boolean {
        if(!main())return false
        val e=entries[v] ?: return false
        if(e.owners.remove(owner)==null)return false
        members.remove(owner,v)
        if(e.owners.isEmpty())entries.remove(v)
        // Host may have changed a property outside the intercepted setter.
        // Do not replace an independently visible host with a stale restore.
        if(e.owners.isNotEmpty() || v.visibility!=View.VISIBLE)write(v,effective(e),apply)
        return true
    }
    fun hostVisibility(v:View,desired:Int):Int? {
        if(isMutating() || !main())return null
        val e=entries[v] ?: return null
        e.desired=desired
        return effective(e)
    }
}
internal object VisibilityConstraints {
    fun resolve(desired:Int,owners:Collection<Int>):Int {
        if(desired!=View.VISIBLE)return desired
        return when {
            View.GONE in owners->View.GONE
            View.INVISIBLE in owners->View.INVISIBLE
            else->desired
        }
    }
}


/** An owner-local weak index; removing one constraint cannot remove another. */
internal class WeakOwnerIndex<T:Any> {
    private val owners=HashMap<String,WeakHashMap<T,Unit>>()
    fun add(owner:String,value:T) { owners.getOrPut(owner) { WeakHashMap() }[value]=Unit }
    fun remove(owner:String,value:T) {
        val values=owners[owner] ?: return
        values.remove(value)
        if(values.isEmpty())owners.remove(owner)
    }
    fun active(owner:String)=owners[owner]?.isNotEmpty()==true
    fun snapshot(owner:String):List<T> = owners[owner]?.keys?.toList().orEmpty()
}
