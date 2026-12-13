package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class HomeCategoryPolicyTest {
    @Test fun unknownNativeIdentityIsOptInAndTitleIsDisplayOnly() {
        val first=HomeCategoryPolicy.candidate("new_native_feed","新频道")!!
        val renamed=HomeCategoryPolicy.candidate("new_native_feed","新名称")!!
        assertEquals("new_native_feed",HomeCategoryPolicy.identity(first))
        assertEquals(first,HomeCategoryPolicy.key("new_native_feed",listOf(first)))
        assertNull(HomeCategoryPolicy.key("different_feed",listOf(first)))
        assertTrue(HomeCategoryPolicy.newKeys(listOf(renamed),listOf(first)).isEmpty())
        assertNull(HomeCategoryPolicy.candidate("video_feed","推荐"))
        assertEquals(SettingsRegistry.ValueType.BOOLEAN,SettingsRegistry.typeOf(first,true))
        assertEquals(listOf(PlayerControlPolicy.MASTER),SettingsCatalog.definition(first).parentKeys)
    }
    @Test fun discoveredAlbumAliasMigratesToExistingSwitch() {
        val alias="player_control_home_dynamic_tab:short_story_feed:合集"
        val key="player_control_home_album_tab"
        assertEquals(key,HomeCategoryPolicy.knownKey("short_story_feed"))
        assertEquals(key,HomeCategoryPolicy.legacyCanonical(alias))
        assertFalse(HomeCategoryPolicy.isDynamic(alias))
        assertNull(HomeCategoryPolicy.candidate("short_story_feed","合集"))
        assertEquals(mapOf(key to true),HomeCategoryPolicy.canonicalize(mapOf(alias to false,key to true)))
        assertEquals(mapOf(key to true),HomeCategoryPolicy.canonicalize(mapOf(alias to true)))
        assertEquals(mapOf(key to false),HomeCategoryPolicy.canonicalize(mapOf(alias to true,key to false)))
        val current=mapOf(alias to true)
        val update=SettingsTransaction.plan(current,mapOf("master_on" to true),SettingsTransaction.Mode.UPDATE)!!
        assertEquals(true,update.writes[key])
        assertTrue(alias in update.removals)
        val mirror=SettingsTransaction.mirror(current,mapOf(alias to true))!!
        assertEquals(true,mirror.writes[key])
        assertTrue(alias in mirror.removals)
        assertEquals(mapOf(key to true),SettingsTransaction.snapshot(current))
    }
    @Test fun newCategoriesAreBoundedAndDuplicateIdentitiesRejected() {
        val keys=(1..80).map { HomeCategoryPolicy.candidate("channel_"+it,"频道"+it)!! }
        assertEquals(HomeCategoryPolicy.LIMIT,HomeCategoryPolicy.newKeys(keys,emptyList()).size)
        assertNull(SettingsTransaction.plan(emptyMap<String,Any>(),keys.associateWith { false },SettingsTransaction.Mode.UPDATE))
    }
}
