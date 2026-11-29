package com.yagay.xhongguo
import org.junit.Assert.*
import org.junit.Test
class TimelinePreferencesTest {
 @Test fun defaultsAndRetiredTrackSettings() {
   val a=TimelinePreferences.read { _,d->d }
   assertEquals(11,a.font);assertEquals(90,a.opacity);assertEquals(0,a.background)
   assertEquals(100,a.horizontal);assertEquals(0,a.mode);assertEquals(10,TimelinePreferences.keys.size)
   assertTrue(TimelinePreferences.retired.intersect(ModuleSettingsStore.INTS).isEmpty())
   TimelinePreferences.specs.forEach {
      assertTrue(ModuleSettingsStore.validInt(it.key,it.default))
      assertFalse(ModuleSettingsStore.validInt(it.key,it.values.last+1))
      assertEquals(SettingsCatalog.Page.PLAYER,SettingsCatalog.page(it.key))
   }
 }
 @Test fun clampValues() {
   val a=TimelinePreferences.read { _,_->999 }
   assertEquals(100,a.horizontal);assertEquals(18,a.font);assertEquals(1,a.mode)
 }
}
