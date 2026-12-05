package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class ConfirmedVideoIdentityTest {
    @Test fun aReusedDecoderCannotAuthorizeTheNextUnconfirmedVideo() {
        assertTrue(ConfirmedVideoIdentity.matches("old","old"))
        assertFalse(ConfirmedVideoIdentity.matches("old","next"))
        assertFalse(ConfirmedVideoIdentity.matches(null,"next"))
        assertFalse(ConfirmedVideoIdentity.matches("old",null))
    }
}
