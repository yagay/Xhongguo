package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class WindowRootOwnershipTest {
    @Test fun keepsCurrentDecorAndOwnedDialogButRejectsForeignActivity() {
        val owner=Any();val foreign=Any();val token=Any()
        assertTrue(WindowRootOwnership.belongs(owner,null,true,null,token,emptyList()))
        assertTrue(WindowRootOwnership.belongs(owner,owner,false,null,token,emptyList()))
        assertFalse(WindowRootOwnership.belongs(owner,foreign,false,token,token,emptyList()))
    }

    @Test fun unknownOverlayKeepsCompatibilityUnlessItsTokenIsKnownForeign() {
        val owner=Any();val ownToken=Any();val foreignToken=Any()
        assertFalse(WindowRootOwnership.belongs(owner,null,false,foreignToken,ownToken,listOf(foreignToken)))
        assertTrue(WindowRootOwnership.belongs(owner,null,false,ownToken,ownToken,listOf(foreignToken)))
        assertTrue(WindowRootOwnership.belongs(owner,null,false,Any(),ownToken,listOf(foreignToken)))
    }
}
