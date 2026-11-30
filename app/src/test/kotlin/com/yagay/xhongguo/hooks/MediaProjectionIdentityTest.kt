package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class MediaProjectionIdentityTest {
    @Test fun separatesVideoTransitionFromSameSessionResume() {
        assertTrue(MediaProjectionIdentity.changed(true,"a","a",1,1))
        assertTrue(MediaProjectionIdentity.changed(false,"a","b",1,1))
        assertTrue(MediaProjectionIdentity.changed(false,null,null,1,2))
        assertFalse(MediaProjectionIdentity.changed(false,"a","a",1,1))
        assertFalse(MediaProjectionIdentity.changed(false,"a",null,-1,-1))
        assertFalse(MediaProjectionIdentity.changed(false,null,"a",-1,-1))
    }
}
