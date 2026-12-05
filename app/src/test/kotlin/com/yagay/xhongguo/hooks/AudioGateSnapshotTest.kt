package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class AudioGateSnapshotTest {
    @Test fun focusAndCallCannotClearEachOther() {
        val gate=PlaybackGate()
        gate.set(PlaybackGate.Blocker.CALL,true)
        gate.set(PlaybackGate.Blocker.FOCUS,true)
        val before=gate.snapshot()
        gate.set(PlaybackGate.Blocker.FOCUS,false)
        assertTrue(gate.hardBlocked())
        assertTrue(gate.isSet(PlaybackGate.Blocker.CALL))
        assertFalse(gate.isSet(PlaybackGate.Blocker.FOCUS))
        assertEquals(setOf(PlaybackGate.Blocker.CALL,PlaybackGate.Blocker.FOCUS),before.blockers)
        gate.set(PlaybackGate.Blocker.HOLD,true)
        gate.set(PlaybackGate.Blocker.CALL,false)
        assertFalse(gate.hardBlocked())
        assertTrue(gate.blocked())
        gate.reset()
        assertFalse(gate.blocked())
        assertNotEquals(before.userEpoch,gate.epoch())
    }
}
