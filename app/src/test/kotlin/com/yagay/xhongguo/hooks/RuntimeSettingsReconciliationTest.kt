package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class RuntimeSettingsReconciliationTest {
    private class Harness {
        private val state=RuntimeSettingsReconciliation()
        private val execution=SettingsExecutionCore(state.order)
        fun seed(snapshot:Map<String,*>)=state.seed(snapshot)
        fun apply(snapshot:Map<String,*>,reconcile:(RuntimeSettingsDelta.Group,Map<String,*>?,Set<String>)->Unit,
                  failed:(RuntimeSettingsDelta.Group,Throwable)->Unit) {
            execution.apply(state.requested(snapshot),{ group->state.execute(group,snapshot,false,reconcile) },failed)
        }
    }
    @Test fun failedGroupRetriesAgainstItsLastSuccessfulSnapshot() {
        val settings=Harness()
        val original=mapOf("status_bar" to false,"default_speed" to false)
        val changed=mapOf("status_bar" to true,"default_speed" to true)
        val calls=mutableListOf<RuntimeSettingsDelta.Group>()
        settings.seed(original)
        settings.apply(changed,reconcile={ group,_,_->
            calls.add(group)
            if(group==RuntimeSettingsDelta.Group.WINDOW)error("test")
        },failed={ _,_-> })
        assertEquals(listOf(RuntimeSettingsDelta.Group.WINDOW,RuntimeSettingsDelta.Group.SPEED),calls)
        calls.clear()
        settings.apply(changed,reconcile={ group,before,delta->
            calls.add(group)
            assertEquals(original,before)
            assertTrue("status_bar" in delta)
        },failed={ _,_->fail("unexpected failure") })
        assertEquals(listOf(RuntimeSettingsDelta.Group.WINDOW),calls)
    }

    @Test fun nestedRevertReconcilesTheGroupThatWasAlreadyRunning() {
        val settings=Harness()
        val original=mapOf("status_bar" to false)
        val changed=mapOf("status_bar" to true)
        val revisions=mutableListOf<Boolean>()
        settings.seed(original)
        settings.apply(changed,reconcile={ _,_,_->
            revisions.add(true)
            settings.apply(original,reconcile={ group,before,delta->
                assertEquals(RuntimeSettingsDelta.Group.WINDOW,group)
                assertEquals(changed,before)
                assertEquals(setOf("status_bar"),delta)
                revisions.add(false)
            },failed={ _,_->fail("unexpected nested failure") })
        },failed={ _,_->fail("unexpected failure") })
        assertEquals(listOf(true,false),revisions)
    }
}
