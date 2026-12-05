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
 @Test fun reconciliationRoutesMapToKnownFeatures() {
    val ids=FeatureTraceCatalog.features().map { it.id }.toSet()
    for(route in listOf("ui-scan-shopping","ui-scan-roots","ui-scan-pause-restore","ui-scan-visibility","ui-scan-release-claims","ui-scan-independent-controls","ui-scan-series-masks","ui-scan-home-masks","ui-scan-bottom-navigation","ui-scan-viewport")) {
        val features=FeatureTraceCatalog.routeFeatures(route)
        assertTrue(route,features.isNotEmpty())
        assertTrue(route,ids.containsAll(features))
    }
 }
 @Test fun nativePlayerUiRegistrationRoutesMapToTheirSettings() {
    for (route in listOf("shortNativeClean", "shortMask", "cnHomeMask")) {
        assertEquals(route, setOf("control_hide"), FeatureTraceCatalog.routeFeatures(route))
    }
    assertEquals(setOf("player_bar"), FeatureTraceCatalog.routeFeatures("gt7c"))
    assertEquals(setOf("player_bar", "top_zone"), FeatureTraceCatalog.routeFeatures("ctS"))
    for(route in listOf("legacy-holder-state-capture","legacy-holder-bind-capture")) {
        assertTrue(FeatureTraceCatalog.routeFeatures(route).contains("restore_controls_pause"))
    }
 }
 @Test fun dynamicRoutesRetainAnchors() {
    for(route in listOf("native-series-page-listener","dynamic-normal-host-observe")) {
        assertEquals(setOf("in_app_continuous_playback","in_app_mini_player"),FeatureTraceCatalog.routeFeatures(route))
    }
    assertEquals(DanmakuMenuPolicy.keys,FeatureTraceCatalog.routeFeatures("danmaku-click-menu"))
    assertTrue(FeatureTraceCatalog.routeFeatures("video-menu-cleaner").containsAll(VideoMenuPolicy.keys))
    for(k in listOf("timeline_enabled","series_current_episode_label","double_tap_comment","in_app_mini_player"))
        assertTrue(FeatureTraceCatalog.anchors(FeatureTraceCatalog.contract(k)).isNotEmpty())
 }
}
