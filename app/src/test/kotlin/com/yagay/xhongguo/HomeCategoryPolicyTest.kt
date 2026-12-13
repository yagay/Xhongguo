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
    @Test fun newCategoriesAreBoundedAndDuplicateIdentitiesRejected() {
        val keys=(1..80).map { HomeCategoryPolicy.candidate("channel_"+it,"频道"+it)!! }
        assertEquals(HomeCategoryPolicy.LIMIT,HomeCategoryPolicy.newKeys(keys,emptyList()).size)
        assertNull(SettingsTransaction.plan(emptyMap<String,Any>(),keys.associateWith { false },SettingsTransaction.Mode.UPDATE))
    }
}
