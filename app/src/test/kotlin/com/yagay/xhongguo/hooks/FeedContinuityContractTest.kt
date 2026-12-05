package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FeedContinuityContractTest {
    @Test fun preservesFourDistinctCallbackRolesAcrossCacheRoundTrip() {
        val callbacks=FeedContinuityContract.Match("nativeHide","nativeShow","nativeDrawerOpen","nativeDrawerClose")
        assertEquals(callbacks,FeedContinuityContract.Match.decode(callbacks.encode()))
        assertNull(FeedContinuityContract.Match.decode(callbacks.copy(drawerClose=callbacks.hidden).encode()))
    }

    @Test fun preservesMainDrawerFieldRolesInTheCachedContract() {
        val drawer=MainDrawerContract.Match("package.Drawer","owner","resumeWhenClosed")
        assertEquals(drawer,MainDrawerContract.Match.decode(drawer.encode()))
        assertNull(MainDrawerContract.Match.decode("package.Drawer|owner|"))
    }
}
