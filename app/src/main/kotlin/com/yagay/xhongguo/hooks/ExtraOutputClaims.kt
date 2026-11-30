package com.yagay.xhongguo.hooks

/** Native command channels share one renderer but have independent lifetimes.
 * The caller serializes access alongside lease reservation. */
internal class ExtraOutputClaims {
    data class Ticket(val channel:Long,val serial:Long,val enable:Boolean)
    private data class Claim(val serial:Long,val busy:Boolean)
    private var serial=0L
    private val claims=HashMap<Long,Claim>()
    fun begin(channel:Long,enable:Boolean):Ticket {
        val t=Ticket(channel,++serial,enable)
        claims[channel]=Claim(t.serial,true)
        return t
    }
    fun finish(t:Ticket,success:Boolean) {
        if(claims[t.channel]?.serial!=t.serial)return
        if(success && !t.enable)claims.remove(t.channel)
    }
    fun busy()=claims.isNotEmpty()
    companion object {
        const val OPTION=Long.MIN_VALUE
        fun output(index:Int)=index.toLong()
    }
}
