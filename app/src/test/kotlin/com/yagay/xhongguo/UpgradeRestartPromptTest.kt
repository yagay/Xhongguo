package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class UpgradeRestartPromptTest {
    @Test fun firstInstallAndMissingHostStayQuiet() {
        assertNull(UpgradeRestartPrompt.pending(10,10,22,"test",null,true))
        assertNull(UpgradeRestartPrompt.pending(10,20,22,"test",null,false))
        assertNull(UpgradeRestartPrompt.pending(0,20,22,"test",null,true))
    }
    @Test fun upgradeIsShownOnceAndNextBuildCanShowAgain() {
        val offered=UpgradeRestartPrompt.pending(10,20,22,"test",null,true)
        assertNotNull(offered)
        assertNull(UpgradeRestartPrompt.pending(10,20,22,"test",offered,true))
        assertNull(UpgradeRestartPrompt.pending(10,30,22,"test",offered,true))
        assertNotNull(UpgradeRestartPrompt.pending(10,30,23,"test",offered,true))
        assertNotNull(UpgradeRestartPrompt.pending(10,30,22,"new-build",offered,true))
    }
}
