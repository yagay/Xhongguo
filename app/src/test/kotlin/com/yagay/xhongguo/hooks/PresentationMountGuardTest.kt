package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PresentationMountGuardTest {
    @Test fun reservationBlocksReentrantAndForeignMounts() {
        val guard=PresentationMountGuard()
        val page=Any();val manager=Any();val engine=Any()
        assertTrue(guard.enter(null,page,engine))
        assertTrue(guard.owns(page,engine))
        assertFalse(guard.enter(null,page,engine))
        assertFalse(guard.enter(null,manager,engine))
        guard.exit(manager,engine)
        assertTrue(guard.owns(page,engine))
        guard.exit(page,engine)
        assertFalse(guard.enter(page,manager,engine))
        assertTrue(guard.enter(page,page,engine))
    }
}
