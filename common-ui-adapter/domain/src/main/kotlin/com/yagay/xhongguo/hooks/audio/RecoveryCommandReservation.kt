package com.yagay.xhongguo.hooks

/** One native play command and one exact confirmation. Reusing an authorization
 * ticket for a retry never lets a delayed old callback finish the new attempt. */
class RecoveryCommandReservation<T:Any> {
    class Attempt<T:Any> internal constructor(val ticket:T)
    private val slot=com.yagay.hook.IdentitySlot<Attempt<T>>()
    fun reserve(ticket:T):Attempt<T>?=Attempt(ticket).takeIf(slot::begin)
    fun owns(ticket:T)=slot.current()?.ticket===ticket
    fun ownsAttempt(attempt:Attempt<T>)=slot.current()===attempt
    fun completeAttempt(attempt:Attempt<T>)=slot.finish(attempt)
    fun complete(ticket:T) { slot.current()?.takeIf { it.ticket===ticket }?.let(slot::finish) }
    fun cancel() { slot.reset() }
}
