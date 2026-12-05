package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeContractStoreTest {
    private val key=NativeContractRegistry.Key("test-a",String::class.java)
    private val other=NativeContractRegistry.Key("test-b",String::class.java)
    private fun claim(k:NativeContractRegistry.Key<String>,s:String)=NativeContractRegistry.claim(k,s)
    private fun loader()=object:ClassLoader() {}
    @Test fun conflictingPublicationDoesNotReplaceOriginal() {
        val store=NativeContractStore();val owner=loader()
        val first=String(charArrayOf('a'))
        assertTrue(store.accept(owner,listOf(claim(key,first))))
        assertTrue(store.accept(owner,listOf(claim(key,String(charArrayOf('a'))))))
        assertSame(first,store.get(owner,key))
        assertFalse(store.accept(owner,listOf(claim(key,"b"))))
        assertSame(first,store.get(owner,key))
    }
    @Test fun coupledRolesAreAtomic() {
        val store=NativeContractStore();val owner=loader()
        assertTrue(store.accept(owner,listOf(claim(other,"original"))))
        assertFalse(store.accept(owner,listOf(claim(key,"new"),claim(other,"conflict"))))
        assertNull(store.get(owner,key))
        assertEquals("original",store.get(owner,other))
    }
    @Test fun liveScopeIsNotEvictedAndCapacityFailureIsAtomic() {
        val store=NativeContractStore(1,1);val owner=loader()
        assertTrue(store.accept(owner,listOf(claim(key,"original"))))
        assertFalse(store.accept(loader(),listOf(claim(key,"other loader"))))
        assertFalse(store.accept(owner,listOf(claim(other,"overflow"))))
        assertEquals("original",store.get(owner,key))
        assertNull(store.get(owner,other))
    }
    @Test fun loadersWithEqualValuesAreStillDistinct() {
        class EqualLoader:ClassLoader() {
            override fun equals(other:Any?)=other is EqualLoader
            override fun hashCode()=1
        }
        val store=NativeContractStore();val a=EqualLoader();val b=EqualLoader()
        assertTrue(store.accept(a,listOf(claim(key,"first"))))
        assertTrue(store.accept(b,listOf(claim(key,"second"))))
        assertEquals("first",store.get(a,key));assertEquals("second",store.get(b,key))
    }
}
