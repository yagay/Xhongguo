package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class SettingsFilenamePolicyTest {
    @Test fun copiesOldValuesOnlyWhenCurrentIsEmpty() {
        val old = mapOf("master_on" to true, "speed" to 1.5f, "count" to 3,
            "_backup_restored" to true, "long" to 4L, "name" to "value", "set" to setOf("a","b"))
        assertEquals(old, SettingsFilenamePolicy.plan(emptyMap<String,Any>(), old))
        assertTrue(SettingsFilenamePolicy.plan(mapOf("master_on" to false), old).isEmpty())
    }

    @Test fun rejectsUnsupportedValuesWithoutChangingOtherEntries() {
        assertEquals(mapOf("valid" to true), SettingsFilenamePolicy.plan(emptyMap<String,Any>(),
            mapOf("valid" to true, "invalid" to listOf(1), "mixed" to setOf("a",2), "null" to null)))
    }

    @Test fun activeFileNameMatchesEdition() {
        assertEquals(if (ModuleIdentity.original) "xhongguo_settings" else "xhongguo_settings_lsposed",
            ModuleIdentity.PREF_FILE)
    }
}
