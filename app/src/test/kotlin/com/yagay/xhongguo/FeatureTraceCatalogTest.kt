package com.yagay.xhongguo
import com.yagay.xhongguo.ui.SettingsSchema
import org.junit.Assert.*
import org.junit.Test
class FeatureTraceCatalogTest {
 @Test fun everySettingHasAnId() {
    val features=FeatureTraceCatalog.features()
    val ids=features.map { it.id }
    assertEquals(ids.size,ids.toSet().size)
    assertTrue(ids.containsAll(SettingsSchema.items.map { it.key }))
    assertTrue(ids.containsAll(ModuleSettingsStore.BOOLEANS+ModuleSettingsStore.INTS+ModuleSettingsStore.FLOATS))
    assertTrue(features.all { it.contract.isNotBlank() && it.defaults.isNotEmpty() })
 }
 @Test fun dynamicRoutesRetainAnchors() {
    assertEquals(DanmakuMenuPolicy.keys,FeatureTraceCatalog.routeFeatures("danmaku-click-menu"))
    assertTrue(FeatureTraceCatalog.routeFeatures("video-menu-cleaner").containsAll(VideoMenuPolicy.keys))
    for(k in listOf("timeline_enabled","series_current_episode_label","double_tap_comment","in_app_mini_player"))
        assertTrue(FeatureTraceCatalog.anchors(FeatureTraceCatalog.contract(k)).isNotEmpty())
 }
}
