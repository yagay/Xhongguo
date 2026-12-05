package com.yagay.xhongguo.hooks

/** Serial collection, metadata and publication stages. A revision change
 * restarts collection; old completions cannot advance a newer revision. */
internal class MediaPresentationCore {
    data class Ticket(val epoch:Long,val phase:Int)
    @Volatile var epoch=0L
        private set
    private var phase=0
    private var captured=-1L
    private var activeTicket:Ticket?=null
    fun invalidate() { epoch++;activeTicket=null }
    fun reset() { invalidate();phase=0;captured=-1L }
    fun inProgress()=phase!=0
    fun begin():Ticket {
        if(captured!=epoch) { phase=0;captured=epoch }
        return Ticket(epoch,phase).also { activeTicket=it }
    }
    fun complete(ticket:Ticket):Boolean {
        if(activeTicket!==ticket || ticket.epoch!=epoch || ticket.phase!=phase || captured!=epoch)return false
        activeTicket=null
        phase=(phase+1)%3
        return true
    }
}
