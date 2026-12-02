package com.yagay.xhongguo.hooks

/** Short duplicate suppression; expired entries always permit a new post. */
internal class RecentPublication<T>(private val windowMs:Long) {
    private var last:T?=null
    private var at=Long.MIN_VALUE
    fun matches(value:T,now:Long)=last==value && now>=at && now-at in 0 until windowMs
    fun published(value:T,now:Long) { last=value;at=now }
    fun clear() { last=null;at=Long.MIN_VALUE }
}
