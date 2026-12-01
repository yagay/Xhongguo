package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class WeakIdentityStoreTest {
    private data class EqualKey(val value:Int)
    @Test fun equalObjectsHaveIndependentStateAndRemoval() {
        val a=EqualKey(1);val b=EqualKey(1)
        val s=WeakIdentityStore<EqualKey,String>()
        s[a]="a";s[b]="b"
        assertEquals("a",s[a]);assertEquals("b",s[b])
        assertEquals(2,s.keys().size)
        assertEquals("a",s.remove(a));assertNull(s[a]);assertEquals("b",s[b])
        assertNull(s[EqualKey(1)])
    }
    @Test fun reentrantCreationRetainsLatestValue() {
        val key=EqualKey(1)
        val store=WeakIdentityStore<EqualKey,Any>()
        val latest=Any()
        val result=store.getOrPut(key) { store[key]=latest;Any() }
        assertSame(latest,result)
        assertSame(latest,store[key])
        assertEquals(1,store.size())
    }
    @Test fun staleRemovalCannotRemoveReplacement() {
        val key=EqualKey(1);val old=Any();val replacement=Any()
        val store=WeakIdentityStore<EqualKey,Any>()
        store[key]=old;store[key]=replacement
        assertFalse(store.removeIfSame(key,old))
        assertSame(replacement,store[key])
        assertTrue(store.removeIfSame(key,replacement))
        assertTrue(store.isEmpty())
    }
    @Test fun independentUiClaimsDoNotCrossEqualObjects() {
        val a=EqualKey(1);val b=EqualKey(1)
        val ledger=VisibilityLedger<EqualKey>(0) { desired,claims->if(claims.isEmpty())desired else claims.max() }
        ledger.claim(a,"controls",8,0)
        ledger.claim(b,"controls",4,0)
        assertEquals(8,ledger.hostRequested(a,0))
        assertEquals(4,ledger.hostRequested(b,0))
        assertEquals(2,ledger.snapshot("controls").size)
        assertEquals(0,ledger.release(a,"controls",8)?.restore)
        assertFalse(ledger.owns(a));assertTrue(ledger.owns(b))
        assertSame(b,ledger.snapshot("controls").single())
    }
}
