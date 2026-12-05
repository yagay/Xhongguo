package com.yagay.xhongguo.hooks

/** Main-thread presentation callbacks carry an epoch. No stale mount
 * or verification may commit after return, dismissal or replacement. */
internal class PresentationEpoch {
    private var epoch = 0L
    fun next():Long = ++epoch
    fun invalidate() { ++epoch }
    fun valid(ticket:Long):Boolean = epoch == ticket
}
