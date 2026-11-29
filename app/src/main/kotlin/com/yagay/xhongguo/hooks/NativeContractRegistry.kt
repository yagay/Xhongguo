package com.yagay.xhongguo.hooks

/** Verified structural contracts and registration evidence are independent
 * of runtime effect. Values are loader-scoped and bounded; only successful
 * validations publish a contract. */
internal object NativeContractRegistry {
    enum class State { DISCOVERED, REGISTERED, FAILED }
    class Key<T:Any>(val id:String,val type:Class<T>)
    private val contracts=object:LinkedHashMap<ClassLoader,MutableMap<Key<*>,Any>>(4,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<ClassLoader,MutableMap<Key<*>,Any>>)=size>4
    }
    @Synchronized fun <T:Any> get(loader:ClassLoader,key:Key<T>):T? =
        contracts[loader]?.get(key)?.let { key.type.cast(it) }
    @Synchronized fun <T:Any> put(loader:ClassLoader,key:Key<T>,value:T):T {
        val bucket=contracts.getOrPut(loader) { linkedMapOf() }
        require(key in bucket || bucket.size<64)
        bucket[key]=value
        return value
    }
    @Synchronized fun <T:Any> clear(loader:ClassLoader,key:Key<T>) {
        contracts[loader]?.remove(key)
    }
    private val entries=LinkedHashMap<Pair<String,String>,State>()
    @Synchronized fun mark(id:String,signature:String,state:State) {
        val key=id to signature
        if(key in entries || entries.size<4096)entries[key]=state
    }
    @Synchronized fun summary():String=State.entries.joinToString(",") { state->
        state.name+"="+entries.values.count { it==state }
    }
}
