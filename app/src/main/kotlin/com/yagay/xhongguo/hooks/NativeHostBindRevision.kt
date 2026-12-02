package com.yagay.xhongguo.hooks

/** Latest original native bind per wrapper. Nested binds may complete before
 * the outer callback, even when both calls use the same host. */
internal class NativeHostBindRevision {
    class Ticket internal constructor()
    private data class Record(val ticket:Ticket,val committed:Boolean)
    private val records=WeakIdentityStore<Any,Record>()

    @Synchronized fun begin(wrapper:Any):Ticket=Ticket().also { records[wrapper]=Record(it,false) }
    @Synchronized fun stamp(wrapper:Any):Ticket?=records[wrapper]?.ticket
    @Synchronized fun current(wrapper:Any,ticket:Ticket?)=stamp(wrapper)===ticket
    @Synchronized fun commit(wrapper:Any,ticket:Ticket):Boolean {
        if(!current(wrapper,ticket))return false
        records[wrapper]=Record(ticket,true)
        return true
    }
    @Synchronized fun settled(wrapper:Any,ticket:Ticket?):Boolean {
        val record=records[wrapper]
        return if(record==null)ticket==null else record.ticket===ticket && record.committed
    }
}
