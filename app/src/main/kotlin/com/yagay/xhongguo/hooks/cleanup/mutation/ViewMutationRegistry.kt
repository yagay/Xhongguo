package com.yagay.xhongguo.hooks

import android.view.View
import android.os.Looper
import android.os.Handler
import com.yagay.xhongguo.LogUtil

/** A single host-requested visibility, independently owned module constraints.
 * Layout and text restoration remain with the feature that changed them. */
internal object ViewMutationRegistry {
    private val ledger=VisibilityLedger<View>(View.VISIBLE,VisibilityConstraints::resolve)
    private val alpha=OwnedPropertyLedger<View,Float>({it.alpha},{v,value->mutate { v.alpha=value }},ViewLayoutMutation::scheduleRestore)
    private val translationX=OwnedPropertyLedger<View,Float>({it.translationX},{v,value->mutate { v.translationX=value }},ViewLayoutMutation::scheduleRestore)
    private val translationY=OwnedPropertyLedger<View,Float>({it.translationY},{v,value->mutate { v.translationY=value }},ViewLayoutMutation::scheduleRestore)
    private val gravity=OwnedPropertyLedger<android.widget.LinearLayout,Int>({it.gravity},{v,value->mutate { v.gravity=value }},ViewLayoutMutation::scheduleRestore)
    fun claimAlpha(v:View,owner:String,value:Float) { if(main())alpha.claim(v,owner,value) }
    fun claimTranslationX(v:View,owner:String,value:Float) { if(main())translationX.claim(v,owner,value) }
    fun claimTranslationY(v:View,owner:String,value:Float) { if(main())translationY.claim(v,owner,value) }
    fun releaseAlpha(v:View,owner:String) { if(main())alpha.release(v,owner) }
    fun releaseTranslationX(v:View,owner:String) { if(main())translationX.release(v,owner) }
    fun releaseTranslationY(v:View,owner:String) { if(main())translationY.release(v,owner) }
    fun gravityBaseline(v:android.widget.LinearLayout)=gravity.baseline(v)
    fun claimGravity(v:android.widget.LinearLayout,owner:String,value:Int) { if(main())gravity.claim(v,owner,value) }
    fun releaseGravity(v:android.widget.LinearLayout,owner:String) { if(main())gravity.release(v,owner) }
    fun gravityViews(owner:String)=gravity.keys(owner)
    fun gravityActive(owner:String)=gravity.active(owner)
    private val mutating=ThreadLocal<Boolean>()
    private val pending=VisibilityRestoreQueue<View>()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var retryScheduled=false
    private fun cancelRetry(v:View,owner:String) { pending.cancel(v,owner) }
    private fun scheduleRetry() {
        if(retryScheduled || !pending.hasEligible())return
        retryScheduled=true
        handler.postDelayed({
            retryScheduled=false
            for((view,owners) in pending.snapshot())for((owner,ticket) in owners) {
                if(ticket.attempt<3 && pending.current(view,owner,ticket))
                    releaseAttempt(view,owner,ticket.attempt+1) { view.visibility=it }
            }
            scheduleRetry()
        },100L)
    }
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    fun isMutating()=mutating.get()==true
    private fun write(v:View,value:Int,apply:(Int)->Unit) {
        if(v.visibility==value)return
        MessageHookAudit.event("view-ledger-write","visibility="+value+" type="+v.javaClass.name)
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
        val ticket=pending.begin(v,owner,attempt)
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
        // A nested host callback may have cancelled this retirement or
        // requested a new one with the same retry number. Never retire it
        // based on the old completion.
        if(released!=null)pending.cancel(v,owner,ticket)
        if(pending.hasEligible())scheduleRetry()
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
