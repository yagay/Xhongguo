package com.yagay.xhongguo
import com.yagay.xhongguo.ui.SettingsSchema
import org.junit.Assert.*
import org.junit.Test
class DanmakuMenuPolicyTest {
 @Test fun independentDefaultsAndCategory() {
   for(key in DanmakuMenuPolicy.keys) {
     assertTrue(key in ModuleSettingsStore.BOOLEANS)
     assertFalse(SettingsCatalog.definition(key).defaultEnabled)
     val item=SettingsSchema.items.single { it.key==key }
     assertEquals(SettingsCatalog.Page.MENUS,item.page)
     assertEquals("播放器 · 弹幕菜单",item.group)
     assertEquals("弹幕点击菜单",com.yagay.xhongguo.ui.SettingsGroups.groupName(item))
   }
   assertEquals(setOf("DIGG"),DanmakuMenuPolicy.hidden { it==DanmakuMenuPolicy.key("DIGG") })
 }
 @Test fun newControlsAreIndependent() {
   for(item in listOf(PlayerControlPolicy.Item.HOT_COMMENT,PlayerControlPolicy.Item.HOT_COMMENT_EXPAND,PlayerControlPolicy.Item.WATCH_FULLSCREEN,PlayerControlPolicy.Item.CLEAR_SCREEN_ENTRY,PlayerControlPolicy.Item.SERIES_SELECTOR,PlayerControlPolicy.Item.SERIES_SELECTOR_ARROW)) {
     val key=PlayerControlPolicy.Option(PlayerControlPolicy.Scope.SERIES,item).key
     assertTrue(key in ModuleSettingsStore.BOOLEANS)
     assertFalse(SettingsCatalog.definition(key).defaultEnabled)
   }
 }
}
