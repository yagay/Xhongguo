package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class ArchitectureReconciliationTest {
    @Test fun runtimeSnapshotDoesNotChangeWithSourceMap() {
        val values=mutableMapOf<String,Any>("master_on" to true,"status_bar" to true,
            "default_speed" to true,"default_speed_value" to 1.5f,"download_limit_total_series" to 42)
        val first=RuntimeFeatureSettings.read(values)
        values["master_on"]=false
        values["status_bar"]=false
        val next=RuntimeFeatureSettings.read(values)
        assertTrue(first.master)
        assertTrue(first.status)
        assertFalse(next.master)
        assertFalse(next.status)
        assertEquals(1.5f,next.speed,0.001f)
        assertEquals(42,next.totalSeries)
    }
    @Test fun runtimeDefaultsPreserveIndependentSettingsEntry() {
        val state=RuntimeFeatureSettings.read(emptyMap<String,Any>())
        assertFalse(state.master)
        assertTrue(state.longPress)
        assertTrue(state.mineShortcuts)
        assertEquals(99999,state.dailyEpisode)
    }
    @Test fun auditedFamiliesDoNotMixMutationTargets() {
        val reference=NativeFamilyContract.reference
        val modern=NativeFamilyContract.modern
        assertNotEquals(reference.host.wrapper,modern.host.wrapper)
        assertNotEquals(reference.host.bind,modern.host.bind)
        assertNotEquals(reference.series.manager,modern.series.manager)
        assertNull(reference.series.previous)
        assertNotNull(modern.series.previous)
    }
    @Test fun indexedAndListTraversalHaveSameOrderAndPruning() {
        val graph=mapOf(0 to listOf(1,2),1 to listOf(3),2 to listOf(4))
        fun children(n:Int)=graph[n].orEmpty()
        val indexed=mutableListOf<Pair<Int,Int>>()
        val listed=mutableListOf<Pair<Int,Int>>()
        fun apply(n:Int,m:Int,log:MutableList<Pair<Int,Int>>):Int {
            log.add(n to m)
            return if(n==1)LegacyUiRules.QUICK else 0
        }
        val mask=LegacyUiRules.QUICK or LegacyUiRules.PROGRESS
        assertTrue(LegacyUiRules.walkIndexed(0,mask,{ children(it).size },
            { n,i->children(n)[i] },apply={ n,m->apply(n,m,indexed) }))
        assertTrue(LegacyUiRules.walkChildren(0,mask,::children,Int.MAX_VALUE){ n,m->apply(n,m,listed) })
        assertEquals(indexed,listed)
        assertEquals(LegacyUiRules.PROGRESS,indexed.single { it.first==3 }.second)
    }
}
