package com.yagay.xhongguo.hooks

/** Main-thread publication ledger. Failed or invalidated requests never
 * suppress a retry; old worker completions cannot clear a newer request. */
internal class PublicationRevision<T:Any>(private val equivalent:(T,T)->Boolean) {
    private data class Request<T>(val ticket:Long,val epoch:Long,val value:T)
    private var serial=0L
    private val requests=RequestSlot<Request<T>>()
    private val request get()=requests.current()
    fun offer(value:T,epoch:Long,force:Boolean=false):Long? {
        val prior=request
        if(!force && prior!=null && prior.epoch==epoch && equivalent(prior.value,value))return null
        val id=++serial
        requests.replace(Request(id,epoch,value))
        return id
    }
    fun complete(ticket:Long,success:Boolean):Boolean {
        val active=request ?: return false
        if(active.ticket!=ticket)return false
        return if(success)requests.current()===active else requests.finish(active)
    }
    fun invalidate() { ++serial;requests.reset() }
}
