package com.yagay.xhongguo
import org.junit.Assert.*
import org.junit.Test
class TimelinePreferencesTest {
 @Test fun defaultsAndRetiredTrackSettings() {
   val a=TimelinePreferences.read { _,d->d }
   assertEquals(10,a.font);assertEquals(90,a.opacity);assertEquals(0,a.background)
   assertEquals(100,a.horizontal);assertEquals(7,TimelinePreferences.keys.size)
   assertTrue(TimelinePreferences.retired.intersect(ModuleSettingsStore.INTS).isEmpty())
   TimelinePreferences.specs.forEach {
      assertTrue(ModuleSettingsStore.validInt(it.key,it.default))
      assertFalse(ModuleSettingsStore.validInt(it.key,it.values.last+1))
      assertEquals(SettingsCatalog.Page.DISPLAY,SettingsCatalog.page(it.key))
      assertEquals(listOf("timeline_enabled"),SettingsCatalog.definition(it.key).parentKeys)
   }
 }
 @Test fun positionChoicesPreserveLegacySemantics() {
   val spec=TimelinePreferences.spec("timeline_horizontal")
   assertEquals(listOf(0,50,100),spec.optionValues)
   assertEquals(listOf("左侧","自动","右侧"),spec.labels)
   for(v in 0..100) {
      val expected=when { v<35->0;v>65->100;else->50 }
      assertEquals(expected,spec.normalize(v))
      assertEquals(expected,TimelinePreferences.read { key,d->if(key==spec.key)v else d }.horizontal)
      assertEquals(spec.labels[spec.optionValues.indexOf(expected)],spec.label(v))
   }
 }
 @Test fun clampValues() {
   val a=TimelinePreferences.read { _,_->999 }
   assertEquals(100,a.horizontal);assertEquals(10,a.font)
 }
}
