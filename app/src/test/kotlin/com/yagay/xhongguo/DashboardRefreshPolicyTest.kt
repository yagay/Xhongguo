package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class DashboardRefreshPolicyTest {
    @Test fun featureToggleDoesNotRebuildUnrelatedDashboard() {
        assertFalse(DashboardRefreshPolicy.rebuild(0,setOf("timeline_enabled"),false))
        assertFalse(DashboardRefreshPolicy.rebuild(3,setOf("master_on"),true))
        assertFalse(DashboardRefreshPolicy.rebuild(1,setOf("ui_theme"),true))
        assertTrue(DashboardRefreshPolicy.rebuild(0,setOf("master_on"),false))
        assertTrue(DashboardRefreshPolicy.rebuild(2,emptySet(),true))
        assertTrue(DashboardRefreshPolicy.rebuild(3,setOf("ui_density"),false))
        assertTrue(DashboardRefreshPolicy.rebuild(2,setOf("*"),false))
    }
}
