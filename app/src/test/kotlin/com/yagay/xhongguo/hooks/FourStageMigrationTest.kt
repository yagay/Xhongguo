package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class FourStageMigrationTest {
    @Test fun staleSettingsStopsLaterUiPorts() {
        val owner=Any()
        var current=true
        var late=false
        val reconciliation=UiReconciliationCore<Any>({owner},{true}) { _,work->work() }
        reconciliation.run(owner,listOf(UiReconciliationCore.Port("first") { current=false },
            UiReconciliationCore.Port("late") { late=true }),{current})
        assertFalse(late)
    }
    @Test fun pendingDisplayReservationBlocksCompetingPreparation() {
        data class Session(val owner:Any,val engine:Any)
        val owner=Any()
        val lease=DisplayLeaseCore<Session>({it.owner},{it.engine})
        val ticket=lease.reserve(owner,Any())!!
        assertFalse(lease.mayPrepare(owner))
        assertFalse(lease.mayPrepare(Any()))
        lease.finish(ticket)
        assertTrue(lease.mayPrepare(owner))
    }
}
