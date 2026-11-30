package com.yagay.xhongguo.hooks

import android.view.View
import android.os.Looper
import android.os.Handler
import com.yagay.xhongguo.LogUtil

/** A single host-requested visibility, independently owned module constraints.
 * Layout and text restoration remain with the feature that changed them. */
internal object ViewMutationRegistry {
    private val ledger=VisibilityLedger<View>(View.VISIBLE,VisibilityConstraints::resolve)
    private val mutating=ThreadLocal<Boolean>()
    private val pending=WeakIdentityStore<View,Map<String,Int>>()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var retryScheduled=false
    private fun cancelRetry(v:View,owner:String) {
        val next=pending[v].orEmpty()-owner
        if(next.isEmpty())pending.remove(v) else pending[v]=next
    }
    private fun scheduleRetry() {
        if(retryScheduled || pending.snapshot().none { (_,owners)->owners.values.any { it<3 } })return
        retryScheduled=true
        handler.postDelayed({
            retryScheduled=false
            for((view,owners) in pending.snapshot())for((owner,attempts) in owners) {
                if(attempts<3 && pending[view]?.get(owner)==attempts)
                    releaseAttempt(view,owner,attempts+1) { view.visibility=it }
            }
            scheduleRetry()
        },100L)
    }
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
        if(main()) { cancelRetry(v,owner);ledger.claim(v,owner,visibility,desired) }
    }
    fun hide(v:View,owner:String,apply:(Int)->Unit)=hide(v,owner,View.GONE,v.visibility,apply)
    fun hide(v:View,owner:String,visibility:Int,desired:Int,apply:(Int)->Unit) {
        if(!main())return
        cancelRetry(v,owner)
        write(v,ledger.claim(v,owner,visibility,desired),apply)
    }
    fun release(v:View,owner:String,apply:(Int)->Unit):Boolean {
        if(!main())return false
        return releaseAttempt(v,owner,0,apply)
    }
    private fun releaseAttempt(v:View,owner:String,attempt:Int,apply:(Int)->Unit):Boolean {
        if(!ledger.owns(v,owner)) { cancelRetry(v,owner);return false }
        pending[v]=pending[v].orEmpty()+(owner to attempt)
        val released=try {
            ledger.release(v,owner,v.visibility) {
                write(v,it,apply)
                v.visibility==it
            }
        } catch(e:Exception) {
            LogUtil.warn("visibility restore failed owner=$owner type=${e.javaClass.simpleName}")
            null
        } catch(e:LinkageError) {
            LogUtil.warn("visibility restore linkage failed owner=$owner type=${e.javaClass.simpleName}")
            null
        }
        if(released!=null)cancelRetry(v,owner)
        else scheduleRetry()
        return released!=null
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
    private val owners=HashMap<String,WeakIdentityStore<T,Unit>>()
    fun add(owner:String,value:T) { owners.getOrPut(owner) { WeakIdentityStore() }[value]=Unit }
    fun remove(owner:String,value:T) {
        val values=owners[owner] ?: return
        values.remove(value)
        if(values.isEmpty())owners.remove(owner)
    }
    fun active(owner:String)=owners[owner]?.isNotEmpty()==true
    fun snapshot(owner:String):List<T> = owners[owner]?.keys().orEmpty()
}
