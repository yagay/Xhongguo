package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.hooks.NativeSettingsRows

class OfficialSettingsCleanupPolicyTest {
    private val policy=OfficialSettingsCleanupPolicy
    private fun row(action:String,title:String,build:String="a".repeat(64))=
        policy.record(build,"producer","row",action,title)!!
    @Test fun nativeIdentityNotTitleControlsRemoval() {
        val original=row("ActionA","选项")
        val renamed=row("ActionA","新名称")
        val unrelated=row("ActionB","选项")
        assertEquals(policy.identity(original),policy.identity(renamed))
        assertNotEquals(policy.identity(original),policy.identity(unrelated))
        assertEquals(setOf(0),policy.removed(policy.unique(listOf(renamed,unrelated,null)),setOf(original),3))
        assertTrue(policy.removed(policy.unique(listOf(original,renamed,null)),setOf(original),3).isEmpty())
        assertTrue(policy.removed(policy.unique(listOf(original)),setOf(original),1).isEmpty())
        assertNotEquals(policy.identity(original),policy.identity(row("ActionA","选项","b".repeat(64))))
    }
    @Test fun actual74732SubclassesAndSharedActionsAreDistinct() {
        val build="741f72f373f7335deca98d26cbc5dc776929bfd7fc730b59008f75b3f9676b58"
        val base="fo6.e"
        val cache=policy.nativeRecord(build,base,"dh4.n","dh4.m","清理缓存")!!
        val other=policy.nativeRecord(build,base,"dh4.i","dh4.m","其他选项")!!
        val subclass=policy.nativeRecord(build,base,"dh4.c1",null,"设置")!!
        assertNotEquals(policy.identity(cache),policy.identity(other))
        assertNotEquals(policy.identity(cache),policy.identity(subclass))
        assertNull(policy.nativeRecord(build,base,base,null,"未知"))
        assertEquals(policy.identity(cache),policy.identity(policy.nativeRecord(build,base,"dh4.n","dh4.m","新版标题")!!))
        val original=listOf(cache,other,subclass)
        val hide=policy.removed(policy.unique(original),setOf(other),original.size)
        assertEquals(setOf(1),hide)
        assertEquals(cache,original[0])
        assertEquals(subclass,original[2])
    }
    @Test fun settingsAreOptInAndPersisted() {
        val item=row("ActionA","选项")
        assertTrue(SettingsRegistry.typeOf(item,true)==SettingsRegistry.ValueType.BOOLEAN)
        assertFalse(SettingsRegistry.defaultBoolean(item))
        assertFalse(SettingsRegistry.defaultBoolean(policy.MASTER))
        assertEquals(listOf(policy.MASTER),SettingsCatalog.definition(item).parentKeys)
        assertEquals(SettingsCatalog.Page.CONTENT,SettingsCatalog.page(item))
        assertEquals(mapOf(item to true),SettingsTransaction.snapshot(mapOf(item to true)))
        assertTrue(policy.newKeys(listOf(row("ActionA","改名")),listOf(item)).isEmpty())
    }
    @Test fun rowContractRequiresSharedHolderAndRoundTrips() {
        val lists=NativeSettingsRows.ListRole("Holder","Adapter",listOf("builder"))
        val row=NativeSettingsRows.RowRole("Holder","Item","Action","click","title","callback")
        val match=NativeSettingsRows.join(listOf(lists),listOf(row)).single()
        assertEquals(match,NativeSettingsRows.Match.decode(match.encode()))
        assertTrue(NativeSettingsRows.join(listOf(lists),listOf(row.copy(holder="Other"))).isEmpty())
        assertNull(NativeSettingsRows.Match.decode(match.encode()+"|builder"))
    }
}
