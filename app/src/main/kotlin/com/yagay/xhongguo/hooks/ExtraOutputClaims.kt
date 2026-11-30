package com.yagay.xhongguo.hooks

/** Native command channels share one renderer but have independent lifetimes.
 * The caller serializes access alongside lease reservation. */
internal class ExtraOutputClaims {
    data class Ticket(val channel:Long,val serial:Long,val enable:Boolean)
    private data class Claim(var serial:Long,var busy:Boolean,val pending:MutableSet<Long>)
    private var serial=0L
    private val claims=HashMap<Long,Claim>()
    fun begin(channel:Long,enable:Boolean):Ticket {
        val t=Ticket(channel,++serial,enable)
        val c=claims.getOrPut(channel) { Claim(t.serial,true,linkedSetOf()) }
        c.serial=t.serial;c.busy=true;c.pending.add(t.serial)
        return t
    }
    fun finish(t:Ticket,success:Boolean) {
        val c=claims[t.channel] ?: return
        if(!c.pending.remove(t.serial))return
        if(c.serial==t.serial)c.busy=!success || t.enable
        else if(!success || t.enable)c.busy=true
        if(!c.busy && c.pending.isEmpty())claims.remove(t.channel)
    }
    fun busy()=claims.isNotEmpty()
    companion object {
        const val OPTION=Long.MIN_VALUE
        fun output(index:Int)=index.toLong()
    }
}
