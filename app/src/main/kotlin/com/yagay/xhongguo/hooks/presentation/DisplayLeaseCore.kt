package com.yagay.xhongguo.hooks

/** The one active display lease shared by both native ownership adapters.
 * A candidate is reserved before native binding; a failed rollback retains
 * the candidate until its owner restores the original native host. */
internal class DisplayLeaseCore<S:Any>(private val owner:(S)->Any,private val engine:(S)->Any) {
    class Reservation internal constructor(val owner:Any,val engine:Any)
    @Volatile var active:S?=null
        private set
    private var reservation:Reservation?=null
    private var published=false
    enum class Phase { EMPTY, RESERVED, ACTIVE }
    fun phase()=if(active!=null)Phase.ACTIVE else if(reservation!=null)Phase.RESERVED else Phase.EMPTY
    fun occupied():Boolean=phase()!=Phase.EMPTY
    fun mayPrepare(requested:Any)=reservation==null && (active?.let { owner(it)===requested } ?: true)
    fun reserve(requested:Any,decoder:Any):Reservation? {
        if(reservation!=null || active!=null)return null
        return Reservation(requested,decoder).also { reservation=it;published=false }
    }
    fun binding(requested:Any,decoder:Any)=!published && reservation?.let { it.owner===requested && it.engine===decoder }==true
    fun publish(ticket:Reservation,value:S) {
        check(reservation===ticket && active==null && !published && owner(value)===ticket.owner && engine(value)===ticket.engine)
        published=true
        active=value
    }
    fun finish(ticket:Reservation) { if(reservation===ticket) { reservation=null;published=false } }
    fun remove(requested:Any,decoder:Any?,matches:(S)->Boolean={true}):S? {
        val old=active ?: return null
        if(owner(old)!==requested || (decoder!=null && engine(old)!==decoder) || !matches(old))return null
        active=null
        return old
    }
}
