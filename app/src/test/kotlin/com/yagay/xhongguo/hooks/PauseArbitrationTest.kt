package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Test

class PauseArbitrationTest {
    @Test fun explicitPauseNeverConsultsProtection() {
        val unexpected = { error("explicit pause consulted a protection provider") }
        assertEquals(PauseArbitration.Result.ALLOW,
            PauseArbitration.choose(true,unexpected,unexpected,unexpected))
    }
    @Test fun internalProtectionWinsWithoutCallingOtherProviders() {
        val unexpected = { error("lower-priority provider consulted") }
        assertEquals(PauseArbitration.Result.IN_APP,
            PauseArbitration.choose(false,{ true },unexpected,unexpected))
    }
    @Test fun miniProtectionWinsBeforeBackground() {
        assertEquals(PauseArbitration.Result.MINI,
            PauseArbitration.choose(false,{ false },{ true },{ error("background consulted") }))
    }
    @Test fun existingBackgroundProviderIsFallback() {
        assertEquals(PauseArbitration.Result.BACKGROUND,
            PauseArbitration.choose(false,{ false },{ false },{ true }))
    }
    @Test fun unknownPauseRemainsNative() {
        assertEquals(PauseArbitration.Result.ALLOW,
            PauseArbitration.choose(false,{ false },{ false },{ false }))
    }
}
