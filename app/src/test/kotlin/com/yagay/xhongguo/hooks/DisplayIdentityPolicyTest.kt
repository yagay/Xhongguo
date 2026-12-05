package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class DisplayIdentityPolicyTest {
    @Test fun requiresSameEngineOwnerGenerationAndVideo() {
        val engine=Any();val owner=Any();val mode=Any()
        fun match(e:Any=engine,g:Long=4,v:String?="vid",o:Any?=owner,m:Any=mode)=
            DisplayIdentityPolicy.same(engine,4,"vid",owner,mode,e,g,v,o,m)
        assertTrue(match())
        assertFalse(match(e=Any()))
        assertFalse(match(g=5))
        assertFalse(match(v="next"))
        assertFalse(match(o=Any()))
        assertFalse(match(o=null))
        assertFalse(match(m=Any()))
    }
    @Test fun nativeEqualsDoesNotAuthorizeDifferentReference() {
        val a=String(charArrayOf('x'));val b=String(charArrayOf('x'));val mode=Any()
        assertEquals(a,b)
        assertFalse(DisplayIdentityPolicy.same(a,1,null,null,mode,b,1,null,null,mode))
    }
}
