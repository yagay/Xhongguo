package com.yagay.xhongguo
import org.junit.Assert.*
import org.junit.Test

class VideoMenuPolicyTest {
    @Test fun optionsAreIndependentAndOptIn() {
        assertEquals(23, VideoMenuPolicy.keys.size)
        for (key in VideoMenuPolicy.keys) {
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
            assertEquals(listOf(VideoMenuPolicy.MASTER), SettingsCatalog.definition(key).parentKeys)
        }
        val selected = VideoMenuPolicy.selected { it == VideoMenuPolicy.MASTER || it == VideoMenuPolicy.key("DOWNLOAD") }
        assertEquals(setOf("DOWNLOAD"), selected)
        assertTrue(VideoMenuPolicy.hide("DOWNLOAD", selected))
        assertFalse(VideoMenuPolicy.hide("DANMAKU", selected))
        assertFalse(VideoMenuPolicy.hide("UNKNOWN", setOf("UNKNOWN")))
        assertTrue(VideoMenuPolicy.selected { it != VideoMenuPolicy.MASTER }.isEmpty())
    }
}
