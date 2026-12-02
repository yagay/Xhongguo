package com.yagay.xhongguo.hooks

/** Publishes holder state only after its original native callback finishes.
 * A nested state callback or bind supersedes the older transition. */
internal class NativeHolderStateCore {
    class Ticket internal constructor(val value:Int)
    private data class Entry(val ticket:Ticket,val committed:Boolean)
    private val entries=WeakNativeRegistry<Entry>()

    @Synchronized fun observe(holder:Any?) {
        entries.touch(holder) { it ?: Entry(Ticket(0),true) }
    }

    @Synchronized fun begin(holder:Any?,value:Int):Ticket? {
        if(holder==null)return null
        return Ticket(value).also { ticket->entries.touch(holder) { Entry(ticket,false) } }
    }

    @Synchronized fun finish(holder:Any?,ticket:Ticket?):Boolean {
        if(holder==null || ticket==null)return false
        val entry=entries.stateOf(holder) ?: return false
        if(entry.ticket!==ticket || entry.committed)return false
        entries.touch(holder) { Entry(ticket,true) }
        return true
    }

    fun current(holder:Any):Ticket?=entries.stateOf(holder)?.takeIf { it.committed }?.ticket
    fun snapshot():List<Pair<Any,Ticket?>> = entries.snapshot().map { (holder,entry)->
        holder to entry.ticket.takeIf { entry.committed }
    }
}
