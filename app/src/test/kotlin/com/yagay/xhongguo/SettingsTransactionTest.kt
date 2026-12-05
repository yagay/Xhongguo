package com.yagay.xhongguo
import org.junit.Assert.*
import org.junit.Test
class SettingsTransactionTest {
    private val empty=emptyMap<String,Any>()
    @Test fun rejectMalformedUpdatesAndMirrorWithoutCoercingDefaults() {
        assertNull(SettingsTransaction.plan(empty,mapOf("master_on" to "true"),SettingsTransaction.Mode.UPDATE))
        assertNull(SettingsTransaction.mirror(mapOf("master_on" to true),mapOf("master_on" to 1)))
        assertNull(SettingsTransaction.plan(empty,mapOf("ui_theme" to 20),SettingsTransaction.Mode.UPDATE))
        assertNull(SettingsTransaction.plan(empty,mapOf("default_speed_value" to Float.NaN),SettingsTransaction.Mode.UPDATE))
    }
    @Test fun modesAreExclusiveAndLegacyConflictHasDeterministicPriority() {
        val conflict=mapOf("in_app_continuous_playback" to true,"in_app_mini_player" to true)
        assertNull(SettingsTransaction.plan(empty,conflict,SettingsTransaction.Mode.UPDATE))
        val restored=SettingsTransaction.plan(empty,conflict,SettingsTransaction.Mode.RESTORE)!!
        assertEquals(false,restored.writes["in_app_mini_player"])
        assertEquals(false,SettingsTransaction.plan(empty,mapOf("in_app_mini_player" to true),SettingsTransaction.Mode.UPDATE)!!.writes["in_app_continuous_playback"])
    }
    @Test fun sharedNavigationMasterIsFrozenOnlyDuringRealUpdate() {
        val m=PlayerControlPolicy.MASTER
        val n=PlayerControlPolicy.NAVIGATION_MASTER
        val old=mapOf(m to true)
        val plan=SettingsTransaction.plan(old,mapOf(m to false),SettingsTransaction.Mode.UPDATE)!!
        assertEquals(true,plan.writes[n])
        assertEquals(false,SettingsTransaction.plan(empty,mapOf(m to true),SettingsTransaction.Mode.UPDATE)!!.writes[n])
        assertFalse(n in SettingsTransaction.plan(empty,mapOf(m to false),SettingsTransaction.Mode.UPDATE,freezeNavigation=false)!!.writes)
        assertFalse(n in SettingsTransaction.plan(old,mapOf(m to true),SettingsTransaction.Mode.RESTORE)!!.writes)
        assertFalse(n in SettingsTransaction.plan(mapOf(m to true,n to false),mapOf(m to false),SettingsTransaction.Mode.UPDATE)!!.writes)
    }
    @Test fun backupAndMirrorKeepDynamicKeysAndRemoveOnlySettings() {
        val key=MineMenuPolicy.shortcutKey("测试入口")
        val old=mapOf("master_on" to true,key to true,"internal_marker" to true)
        val p=SettingsTransaction.plan(old,mapOf("ui_theme" to 1),SettingsTransaction.Mode.RESTORE)!!
        assertEquals(setOf("master_on",key),p.removals)
        assertEquals(true,SettingsTransaction.snapshot(old)[key])
        assertEquals(true,SettingsTransaction.mirror(empty,mapOf(key to true))!!.writes[key])
        assertEquals(setOf(key),SettingsTransaction.mirror(old,mapOf("master_on" to true))!!.removals)
        assertNull(SettingsTransaction.backupValue("ui_theme",1.5))
        assertEquals(1,SettingsTransaction.backupValue("ui_theme",1L))
    }
}
