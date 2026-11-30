package com.yagay.xhongguo.hooks

/** Latest original native bind per wrapper. Nested binds may complete before
 * the outer callback, even when both calls use the same host. */
internal class NativeHostBindRevision {
    class Ticket internal constructor()
    private val pending=WeakIdentityStore<Any,Ticket>()

    fun begin(wrapper:Any):Ticket=Ticket().also { pending[wrapper]=it }
    fun current(wrapper:Any,ticket:Ticket)=pending[wrapper]===ticket
}
