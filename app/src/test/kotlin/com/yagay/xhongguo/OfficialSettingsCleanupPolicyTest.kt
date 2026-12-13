package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.NativeSettingsRows

class OfficialSettingsCleanupPolicyTest {
    private val policy=OfficialSettingsCleanupPolicy
    private fun row(id:String,title:String)=policy.record("settings_root",id,title)!!
    @Test fun nativeBusinessIdentityNotTitleControlsRemoval() {
        val original=row("root_night_mode","夜间模式")
        val renamed=row("root_night_mode","新名称")
        val unrelated=row("other_item","夜间模式")
        assertEquals(policy.identity(original),policy.identity(renamed))
        assertNotEquals(policy.identity(original),policy.identity(unrelated))
        assertEquals(setOf(0),policy.removed(policy.unique(listOf(renamed,unrelated,null)),setOf(original),3))
        assertTrue(policy.removed(policy.unique(listOf(original,renamed,null)),setOf(original),3).isEmpty())
        assertTrue(policy.removed(policy.unique(listOf(original)),setOf(original),1).isEmpty())
        assertNull(policy.record("reader","root_night_mode","夜间模式"))
        assertNull(policy.record("audio","root_night_mode","夜间模式"))
        assertNull(policy.record("settings_root","", "无身份"))
    }
    @Test fun settingsAreOptInAndPersisted() {
        val item=row("root_night_mode","夜间模式")
        assertTrue(SettingsRegistry.typeOf(item,true)==SettingsRegistry.ValueType.BOOLEAN)
        assertFalse(SettingsRegistry.defaultBoolean(item))
        assertFalse(SettingsRegistry.defaultBoolean(policy.MASTER))
        assertEquals(listOf(policy.MASTER),SettingsCatalog.definition(item).parentKeys)
        assertEquals(SettingsCatalog.Page.CONTENT,SettingsCatalog.page(item))
        assertEquals(mapOf(item to true),SettingsTransaction.snapshot(mapOf(item to true)))
        assertTrue(policy.newKeys(listOf(row("root_night_mode","改名")),listOf(item)).isEmpty())
    }
    @Test fun actual74732KmpContractRoundTrips() {
        val match=NativeSettingsRows.Match("q","v96.e","v96.a","c","a","tf6.c","a","e")
        assertEquals(match,NativeSettingsRows.Match.decode(match.encode()))
        assertNull(NativeSettingsRows.Match.decode(match.encode()+"|extra"))
        assertNull(NativeSettingsRows.Match.decode("old|row|contract"))
    }
}
