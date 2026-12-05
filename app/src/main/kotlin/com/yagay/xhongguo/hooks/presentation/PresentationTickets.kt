package com.yagay.xhongguo.hooks

/** Shared physical identity store; old frame checks cannot mutate a newer
 * host. A retired engine never retains an entry via a strong key. */
internal class PresentationTickets {
    private val entries=WeakIdentityStore<Any,Long>()
    private var serial=0L
    @Synchronized fun ticket(engine:Any):Long=entries[engine] ?: 0L
    @Synchronized fun advance(engine:Any):Long=(++serial).also { entries[engine]=it }
}
