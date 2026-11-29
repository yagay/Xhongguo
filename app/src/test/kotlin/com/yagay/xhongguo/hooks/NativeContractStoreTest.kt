package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class NativeContractStoreTest {
    @Test fun contractsAreTypedAndLoaderScoped() {
        val a=object:ClassLoader(){}
        val b=object:ClassLoader(){}
        val key=NativeContractRegistry.Key("test",String::class.java)
        assertNull(NativeContractRegistry.get(a,key))
        assertEquals("value",NativeContractRegistry.put(a,key,"value"))
        assertEquals("value",NativeContractRegistry.get(a,key))
        assertNull(NativeContractRegistry.get(b,key))
        NativeContractRegistry.clear(a,key)
        assertNull(NativeContractRegistry.get(a,key))
    }
}
