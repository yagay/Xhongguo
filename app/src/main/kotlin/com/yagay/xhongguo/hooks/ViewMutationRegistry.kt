package com.yagay.xhongguo.hooks

import android.view.View
import android.os.Looper
import java.util.WeakHashMap

/** A single host-requested visibility, independently owned module constraints.
 * Layout and text restoration remain with the feature that changed them. */
internal object ViewMutationRegistry {
    private val ledger=VisibilityLedger<View>(View.VISIBLE,VisibilityConstraints::resolve)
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
    fun owns(v:View):Boolean=main() && ledger.owns(v)
    fun owns(v:View,owner:String):Boolean=main() && ledger.owns(v,owner)
    fun desired(v:View):Int?=if(main())ledger.desired(v) else null
    fun active(owner:String):Boolean=main() && ledger.active(owner)
    fun snapshot(owner:String):List<View> = if(main())ledger.snapshot(owner) else emptyList()
    fun claim(v:View,owner:String,visibility:Int,desired:Int=v.visibility) {
        if(main())ledger.claim(v,owner,visibility,desired)
    }
    fun hide(v:View,owner:String,apply:(Int)->Unit)=hide(v,owner,View.GONE,v.visibility,apply)
    fun hide(v:View,owner:String,visibility:Int,desired:Int,apply:(Int)->Unit) {
        if(!main())return
        write(v,ledger.claim(v,owner,visibility,desired),apply)
    }
    fun release(v:View,owner:String,apply:(Int)->Unit):Boolean {
        if(!main())return false
        val released=ledger.release(v,owner,v.visibility) ?: return false
        released.restore?.let { write(v,it,apply) }
        return true
    }
    fun hostVisibility(v:View,desired:Int):Int? =
        if(isMutating() || !main())null else ledger.hostRequested(v,desired)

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
