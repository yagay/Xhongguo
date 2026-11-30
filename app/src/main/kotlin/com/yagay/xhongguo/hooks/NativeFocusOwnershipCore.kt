package com.yagay.xhongguo.hooks

/** The latest granted native focus client is the only observed owner.
 * Abandoning a previous request cannot reinstate or retire another client. */
internal class NativeFocusOwnershipCore {
    data class Client(val request:Any,val listener:Any?,val gain:Int,val observable:Boolean,val epoch:Long)
    private data class State(val client:Client?,val epoch:Long)
    @Volatile private var state=State(null,0L)
    fun current()=state.client
    @Synchronized fun granted(request:Any,listener:Any?,gain:Int,observable:Boolean):Client {
        val epoch=state.epoch+1
        val client=Client(request,listener,gain,observable,epoch)
        state=State(client,epoch)
        return client
    }
    @Synchronized fun abandon(request:Any?):Long? {
        val old=state
        if(request==null || old.client?.request!==request)return null
        val epoch=old.epoch+1
        state=State(null,epoch)
        return epoch
    }
    fun vacant(epoch:Long):Boolean {
        val now=state
        return now.client==null && now.epoch==epoch
    }
    fun listener(listener:Any?):Client?=state.client?.takeIf {
        listener!=null && it.observable && it.listener===listener
    }
    fun valid(client:Client)=state.client===client
}
