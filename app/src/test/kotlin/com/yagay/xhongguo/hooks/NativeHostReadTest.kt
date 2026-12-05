package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeHostReadTest {
    class Fake {
        @JvmField var renamed:Any?=null
        @JvmField var invocations=0
        fun dangerousFactory():Any { invocations++;return Any() }
    }
    @Test fun nullFieldNeverInvokesFactory() {
        val fake=Fake()
        val reader=NativeHostRead(Fake::class.java.getField("renamed"),Fake::class.java.getMethod("dangerousFactory"))
        assertNull(reader(fake))
        assertEquals(0,fake.invocations)
        val value=Any();fake.renamed=value
        assertSame(value,reader(fake))
        assertEquals(0,fake.invocations)
        assertNull(reader(Any()))
    }
}
