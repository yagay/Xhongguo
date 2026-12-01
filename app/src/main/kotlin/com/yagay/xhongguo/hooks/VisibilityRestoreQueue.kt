package com.yagay.xhongguo.hooks

/** Weak identity queue for restoration attempts, separate from the ledger's
 * visibility baseline. The same retry count is not the same transaction. */
internal class VisibilityRestoreQueue<V:Any> {
    class Ticket(val attempt:Int)
    private val entries=WeakIdentityStore<V,Map<String,Ticket>>()
    fun begin(view:V,owner:String,attempt:Int):Ticket = Ticket(attempt).also {
        entries[view]=entries[view].orEmpty()+(owner to it)
    }
    fun current(view:V,owner:String,ticket:Ticket)=entries[view]?.get(owner)===ticket
    fun cancel(view:V,owner:String,expected:Ticket?=null):Boolean {
        val before=entries[view] ?: return false
        val existing=before[owner] ?: return false
        if(expected!=null && existing!==expected)return false
        val next=before-owner
        if(next.isEmpty())entries.remove(view) else entries[view]=next
        return true
    }
    fun snapshot()=entries.snapshot()
    fun hasEligible()=snapshot().any { (_,owners)->owners.values.any { it.attempt<3 } }
}
