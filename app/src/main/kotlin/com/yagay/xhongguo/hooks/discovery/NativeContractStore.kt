package com.yagay.xhongguo.hooks

import java.util.IdentityHashMap

/** Process-local immutable contract publications. A reflection member retains
 * its declaring loader, so a weak key would not release this value. Bound the
 * store and refuse new scopes rather than evicting live hook contracts. */
internal class NativeContractStore(private val loaderLimit:Int=4,private val roleLimit:Int=64) {
    class Claim(val key:NativeContractRegistry.Key<*>,val value:Any,val agrees:(Any)->Boolean)
    private val scopes=IdentityHashMap<ClassLoader,MutableMap<NativeContractRegistry.Key<*>,Any>>()
    @Synchronized fun <T:Any> get(loader:ClassLoader,key:NativeContractRegistry.Key<T>):T? =
        scopes[loader]?.get(key)?.let { key.type.cast(it) }
    @Synchronized fun <T:Any> cache(loader:ClassLoader,key:NativeContractRegistry.Key<T>,value:T):T {
        get(loader,key)?.let { return it }
        check(accept(loader,listOf(Claim(key,value) { false }))) { "Native contract capacity exhausted" }
        return value
    }
    @Synchronized fun accept(loader:ClassLoader,claims:List<Claim>):Boolean {
        if(claims.isEmpty() || claims.map { it.key }.distinct().size!=claims.size)return false
        val existing=scopes[loader]
        if(existing==null && scopes.size>=loaderLimit)return false
        if((existing?.size ?: 0)+claims.count { existing?.containsKey(it.key)!=true }>roleLimit)return false
        // Validate every member before publishing any of them. Identical
        // rediscovery retains the original object captured by hook callbacks.
        if(claims.any { c->!c.key.type.isInstance(c.value) ||
                existing?.get(c.key)?.let { !c.agrees(it) }==true })return false
        val bucket=existing ?: linkedMapOf<NativeContractRegistry.Key<*>,Any>().also { scopes[loader]=it }
        for(claim in claims)if(!bucket.containsKey(claim.key))bucket[claim.key]=claim.value
        return true
    }
}
