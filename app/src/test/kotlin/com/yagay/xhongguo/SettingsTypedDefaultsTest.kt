package com.yagay.xhongguo
import com.yagay.xhongguo.hooks.RuntimeSettingsValues
import com.yagay.xhongguo.hooks.RuntimeFeatureSettings
import org.junit.Assert.*
import org.junit.Test
class SettingsTypedDefaultsTest {
    @Test fun runtimeAndPersistedDefaultsAgree() {
        val p=RuntimeSettingsValues(emptyMap<String,Any>())
        for(key in SettingsRegistry.booleanKeys)assertEquals(SettingsRegistry.defaultValue(key),p.getBoolean(key))
        for(key in SettingsRegistry.intKeys)assertEquals(SettingsRegistry.defaultValue(key),p.getInt(key))
        for(key in SettingsRegistry.floatKeys)assertEquals(SettingsRegistry.defaultValue(key),p.getFloat(key))
        val settings=RuntimeFeatureSettings.read(p)
        assertEquals(SettingsRegistry.defaultBoolean("video_longpress_settings"),settings.longPress)
        assertEquals(SettingsRegistry.defaultBoolean("hide_all_ads"),settings.ads)
        assertEquals(SettingsRegistry.defaultBoolean("hide_mine_shortcuts"),settings.mineShortcuts)
    }
    @Test fun unknownAndInvalidNumericValuesRemainDistinct() {
        assertNull(SettingsRegistry.typeOf("not_a_real_setting"))
        assertNull(SettingsRegistry.defaultValue("not_a_real_setting"))
        val p=RuntimeSettingsValues(mapOf(SettingsRegistry.EXTERNAL_RESUME_DELAY to 20000))
        assertEquals(10000,p.normalizedInt(SettingsRegistry.EXTERNAL_RESUME_DELAY))
    }
}
