package com.yagay.xhongguo.hooks

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference

/** Weak identity-keyed state. No native equals/hashCode calls; values must
 * not retain their own keys. Reference queue cleanup keeps lookup bounded. */
internal class WeakIdentityStore<K:Any,V:Any> {
    private class Key<K:Any>(value:K,queue:ReferenceQueue<K>?=null):WeakReference<K>(value,queue) {
        private val hash=System.identityHashCode(value)
        override fun hashCode()=hash
        override fun equals(other:Any?):Boolean {
            if(this===other)return true
            val value=get() ?: return false
            return other is Key<*> && value===other.get()
        }
    }
    private val queue=ReferenceQueue<K>()
    private val data=HashMap<Key<K>,V>()
    private fun prune() {
        while(true) { val dead=queue.poll() ?: break;data.remove(dead) }
    }
    @Synchronized operator fun get(key:K?):V? {
        prune();return key?.let { data[Key(it)] }
    }
    @Synchronized fun put(key:K,value:V):V? {
        prune();return data.put(Key(key,queue),value)
    }
    operator fun set(key:K,value:V) { put(key,value) }
    fun containsKey(key:K?)=get(key)!=null
    @Synchronized fun remove(key:K):V? { prune();return data.remove(Key(key)) }
    @Synchronized fun clear() { data.clear();prune() }
    @Synchronized fun snapshot():List<Pair<K,V>> {
        prune();return data.mapNotNull { (key,value)->key.get()?.let { it to value } }
    }
    fun keys()=snapshot().map { it.first }
    @Synchronized fun isEmpty():Boolean { prune();return data.isEmpty() }
    fun isNotEmpty()=!isEmpty()
}
