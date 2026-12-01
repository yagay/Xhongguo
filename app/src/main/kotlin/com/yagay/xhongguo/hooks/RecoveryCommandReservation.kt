package com.yagay.xhongguo.hooks

/** One native play command and one exact confirmation. Reusing an authorization
 * ticket for a retry never lets a delayed old callback finish the new attempt. */
internal class RecoveryCommandReservation<T:Any> {
    class Attempt<T:Any> internal constructor(val ticket:T)
    private var active:Attempt<T>?=null
    @Synchronized fun reserve(ticket:T):Attempt<T>? {
        if(active!=null)return null
        return Attempt(ticket).also { active=it }
    }
    @Synchronized fun owns(ticket:T)=active?.ticket===ticket
    @Synchronized fun ownsAttempt(attempt:Attempt<T>)=active===attempt
    @Synchronized fun completeAttempt(attempt:Attempt<T>):Boolean {
        if(active!==attempt)return false
        active=null;return true
    }
    @Synchronized fun complete(ticket:T) { if(active?.ticket===ticket)active=null }
    @Synchronized fun cancel() { active=null }
}
