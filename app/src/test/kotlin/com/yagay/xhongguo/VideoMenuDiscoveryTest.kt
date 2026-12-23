package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class VideoMenuDiscoveryTest {
    @Test fun onlyUniqueNativeIdsAreOffered() {
        val p=VideoMenuPolicy
        val valid=p.discoveredKey("CAST_TO_SCREEN")!!
        assertEquals(listOf(valid),p.discover(listOf("CAST_TO_SCREEN","CLIP_VIDEO","CLIP_VIDEO","REPORT","UNKNOWN","bad id",null)))
        assertNull(p.discoveredKey("A"))
    }

    @Test fun newChoicesStayVisibleUntilExplicitlyChanged() {
        val p=VideoMenuPolicy
        val key=p.discoveredKey("CAST_TO_SCREEN")!!
        val allow=SurfaceAllowlist.key(key)
        val initial=mapOf(key to false,p.ALLOWLIST to true)
        val hide=p.hidden(initial.keys,true) { key,default->initial[key] ?: default }
        assertFalse("CAST_TO_SCREEN" in hide)
        assertFalse("REPORT" in hide)
        assertFalse("SUPPORT_LISTEN_EXIT" in hide)
        assertTrue("SPEED" in hide)
        val updated=initial+(allow to false)
        assertTrue("CAST_TO_SCREEN" in p.hidden(updated.keys,true) { key,default->updated[key] ?: default })
        val black=mapOf(key to true,p.MASTER to true)
        assertEquals(setOf("CAST_TO_SCREEN"),p.hidden(black.keys,false) { key,default->black[key] ?: default })
    }

    @Test fun discoveredRowsUseTheSameMenuListInEitherMode() {
        val p=VideoMenuPolicy
        val key=p.discoveredKey("CAST_TO_SCREEN")!!
        val previous=p.discovered.keys.toList()
        val allow=SurfaceAllowlist.key(key)
        try {
            p.remember(previous+key)
            val black=com.yagay.xhongguo.ui.SettingsSchema.visibleItems { false }
            val white=com.yagay.xhongguo.ui.SettingsSchema.visibleItems { it==p.ALLOWLIST }
            assertTrue(black.any { it.key==key && it.parents==listOf(p.MASTER) })
            assertTrue(white.any { it.key==allow && it.parents==listOf(p.ALLOWLIST) })
            assertFalse(black.any { it.key==allow })
            assertFalse(white.any { it.key==key })
        } finally {
            p.remember(previous)
        }
    }

    @Test fun snapshotTreatsBothModesAsOneBoundedIdentity() {
        val p=VideoMenuPolicy
        val key=p.discoveredKey("CAST_TO_SCREEN")!!
        val allow=SurfaceAllowlist.key(key)
        assertTrue(SettingsTransaction.known(key))
        assertTrue(SettingsTransaction.known(allow))
        assertTrue(SettingsRegistry.defaultBoolean(allow))
        assertFalse(SettingsRegistry.defaultBoolean(key))
        assertEquals(setOf("CAST_TO_SCREEN"),p.discoveredIds(listOf(key,allow)))
        val over=(0..p.LIMIT).associate { p.discoveredKey("CAST_GROUP_"+it)!! to false }
        assertNull(SettingsTransaction.plan(emptyMap<String,Boolean>(),over,SettingsTransaction.Mode.UPDATE))
        assertNull(RemoteConfigPolicy.decode(RemoteConfigPolicy.encode(over,1)))
    }
}
