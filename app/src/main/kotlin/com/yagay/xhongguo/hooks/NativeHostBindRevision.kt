package com.yagay.xhongguo.hooks

/** Latest original native bind per wrapper. Nested binds may complete before
 * the outer callback, even when both calls use the same host. */
internal class NativeHostBindRevision {
    class Ticket internal constructor()
    private val pending=WeakIdentityStore<Any,Ticket>()
    private val completed=WeakIdentityStore<Any,Ticket>()

    @Synchronized fun begin(wrapper:Any):Ticket=Ticket().also { pending[wrapper]=it }
    @Synchronized fun stamp(wrapper:Any):Ticket?=pending[wrapper]
    @Synchronized fun current(wrapper:Any,ticket:Ticket?)=pending[wrapper]===ticket
    @Synchronized fun commit(wrapper:Any,ticket:Ticket):Boolean {
        if(!current(wrapper,ticket))return false
        completed[wrapper]=ticket
        return true
    }
    @Synchronized fun settled(wrapper:Any,ticket:Ticket?):Boolean =
        current(wrapper,ticket) && completed[wrapper]===ticket
}
