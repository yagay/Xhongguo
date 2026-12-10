package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class DiscoveryRecoveryTest {
    @Test fun corruptOutcomeInvalidatesOnlyAffectedRoleAndDependents() {
        val roles=setOf("selector","controller","gesture")
        val invalid=DexRoleCache.invalidOutcomes(roles) {
            if(it=="selector")"BROKEN" else "MATCHED"
        }
        assertEquals(setOf("selector"),invalid)
        assertEquals(setOf("gesture"),DexRoleCache.reusable(roles,invalid))
    }
    @Test fun deferredAndErrorAreNotReusable() {
        assertEquals(setOf("gesture","popup"),DexRoleCache.invalidOutcomes(setOf("gesture","popup","selector")) {
            when(it) { "gesture"->"DEFERRED";"popup"->"ERROR";else->"NO_MATCH" }
        })
    }
}
