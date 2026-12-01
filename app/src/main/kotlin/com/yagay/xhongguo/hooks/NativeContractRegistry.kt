package com.yagay.xhongguo.hooks

/** Verified structural contracts and registration evidence are independent
 * of runtime effect. Values are loader-scoped and bounded; only successful
 * validations publish a contract. */
internal object NativeContractRegistry {
    enum class State { DISCOVERED, REGISTERED, FAILED }
    class Key<T:Any>(val id:String,val type:Class<T>)
    private val contracts=NativeContractStore()
    @Synchronized fun <T:Any> get(loader:ClassLoader,key:Key<T>):T? = contracts.get(loader,key)
    /** Lazy, deterministic compatibility caches may reuse the original binding,
     * but must never overwrite a binding used by installed callbacks. */
    @Synchronized fun <T:Any> put(loader:ClassLoader,key:Key<T>,value:T):T =
        contracts.cache(loader,key,value)
    fun <T:Any> claim(key:Key<T>,value:T,same:(T,T)->Boolean={ a,b->a==b }) =
        NativeContractStore.Claim(key,value) { existing->same(key.type.cast(existing),value) }
    fun <T:Any> accept(loader:ClassLoader,key:Key<T>,value:T,same:(T,T)->Boolean={ a,b->a==b }):Boolean =
        acceptAll(loader,claim(key,value,same))
    @Synchronized fun acceptAll(loader:ClassLoader,vararg claims:NativeContractStore.Claim):Boolean {
        val accepted=contracts.accept(loader,claims.toList())
        if(!accepted)runCatching { com.yagay.xhongguo.LogUtil.warn("Native contract publication rejected: "+claims.joinToString { it.key.id }) }
        return accepted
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
