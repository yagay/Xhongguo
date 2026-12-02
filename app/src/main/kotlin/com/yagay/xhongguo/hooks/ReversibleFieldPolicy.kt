package com.yagay.xhongguo.hooks

/** Keep host changes, revert only the exact value installed by this owner. */
internal object ReversibleFieldPolicy {
    fun <T> baseline(current:T,original:T,applied:T):T = if(current==applied)original else current
}
