package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class RemoteConfigPolicyTest {
    @Test fun missingOrMalformedReplicaIsNeverAConfiguredSnapshot() {
        assertNull(RemoteConfigPolicy.decode(emptyMap<String,Any>()))
        assertNull(RemoteConfigPolicy.decode(mapOf(RemoteConfigPolicy.SCHEMA to 1,RemoteConfigPolicy.REVISION to 0L)))
        assertNull(RemoteConfigPolicy.decode(mapOf(RemoteConfigPolicy.SCHEMA to 2,RemoteConfigPolicy.REVISION to 8L)))
        assertNull(RemoteConfigPolicy.decode(mapOf(RemoteConfigPolicy.SCHEMA to 1,RemoteConfigPolicy.REVISION to 8L,"master_on" to "true")))
        assertNull(RemoteConfigPolicy.decode(RemoteConfigPolicy.encode(mapOf("in_app_mini_player" to true,"in_app_continuous_playback" to true),8L)))
    }
    @Test fun roundTripPreservesTypesAndAllKnownFeatureValues() {
        val values=mapOf("master_on" to true,SettingsKeys.DISABLE_DOUBLE_TAP to true,VideoGesturePolicy.REVEAL to true,
            "default_speed_value" to 1.5f,"ui_density" to 1,MineMenuPolicy.dynamicKey("设置") to false,
            "_backup_restored" to true,"unknown_metadata" to "ignored")
        val snap=RemoteConfigPolicy.decode(RemoteConfigPolicy.encode(values,9L))!!
        assertEquals(9L,snap.revision)
        assertEquals(SettingsTransaction.snapshot(values),snap.values)
        assertTrue(snap.values.keys.all(SettingsTransaction::known))
        assertFalse(snap.values.containsKey(RemoteConfigPolicy.REVISION))
    }
    @Test fun configuredEmptyRestoreIsNotMissingAndClearsOldKnownSettings() {
        val snap=RemoteConfigPolicy.decode(RemoteConfigPolicy.encode(emptyMap<String,Any>(),10L))!!
        assertTrue(snap.values.isEmpty())
        assertTrue(RemoteConfigPolicy.usable(snap,9L))
        val plan=SettingsTransaction.mirror(mapOf("master_on" to true,"_backup_restored" to true),snap.values)!!
        assertEquals(setOf("master_on"),plan.removals)
    }
    @Test fun revisionsPreventRollbackEvenWhenWallClockMovesBack() {
        assertEquals(101L,RemoteConfigPolicy.nextRevision(100,90,50))
        assertEquals(201L,RemoteConfigPolicy.nextRevision(100,200,50))
        val snap=RemoteConfigPolicy.decode(RemoteConfigPolicy.encode(mapOf("master_on" to true),99L))!!
        assertFalse(RemoteConfigPolicy.usable(snap,100L))
        assertTrue(RemoteConfigPolicy.usable(snap,99L))
        assertFalse(RemoteConfigPolicy.usable(null,0L))
    }
}
