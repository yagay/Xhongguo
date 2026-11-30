package com.yagay.xhongguo.hooks

/** The one active display lease shared by both native ownership adapters.
 * A candidate is reserved before native binding; a failed rollback retains
 * the candidate until its owner restores the original native host. */
internal class DisplayLeaseCore<S:Any>(private val owner:(S)->Any,private val engine:(S)->Any) {
    class Reservation internal constructor(val owner:Any,val engine:Any)
    @Volatile var active:S?=null
        private set
    private var reservation:Reservation?=null
    fun mayReserve(requested:Any)=active?.let { owner(it)===requested } ?: true
    fun reserve(requested:Any,decoder:Any):Reservation? {
        if(reservation!=null || !mayReserve(requested))return null
        return Reservation(requested,decoder).also { reservation=it }
    }
    fun binding(requested:Any,decoder:Any)=reservation?.let { it.owner===requested && it.engine===decoder }==true
    fun publish(ticket:Reservation,value:S):S? {
        check(reservation===ticket && owner(value)===ticket.owner && engine(value)===ticket.engine)
        val old=active
        active=value
        return old
    }
    fun finish(ticket:Reservation) { if(reservation===ticket)reservation=null }
    fun remove(requested:Any,decoder:Any?):S? {
        val old=active ?: return null
        if(owner(old)!==requested || (decoder!=null && engine(old)!==decoder))return null
        active=null
        return old
    }
}
