package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.hooks.RuntimeSettingsDelta.Group

/** Reconciliation evidence only. RuntimeSettingsEngine owns the sole executor;
 * a failed group retains its last successful snapshot for the next retry. */
internal class RuntimeSettingsReconciliation {
    val order=listOf(Group.CLEANUP,Group.PRESENTATION,Group.WINDOW,Group.NOTIFICATION,Group.QUALITY,Group.SPEED)
    private val reconciled=mutableMapOf<Group,Map<String,*>>()
    private var runningGroup:Group?=null
    private val failed=linkedSetOf<Group>()
    fun seed(snapshot:Map<String,*>) {
        for(group in order)reconciled.putIfAbsent(group,snapshot)
    }
    private fun delta(group:Group,snapshot:Map<String,*>,force:Boolean):Set<String> {
        val before=reconciled[group]
        val keys=if(before==null)emptySet() else RuntimeSettingsDelta.changed(before,snapshot)
        return if(force || before==null)keys+"master_on" else keys
    }
    fun requested(snapshot:Map<String,*>,force:Boolean=false):Set<Group> =
        order.filterTo(linkedSetOf()) { force || it==runningGroup || it in failed || it in RuntimeSettingsDelta.groups(delta(it,snapshot,force)) }
    fun execute(group:Group,snapshot:Map<String,*>,force:Boolean,
                reconcile:(Group,Map<String,*>?,Set<String>)->Unit) {
        runningGroup=group
        try {
            reconcile(group,reconciled[group],delta(group,snapshot,force))
            reconciled[group]=snapshot
            failed.remove(group)
        } catch(error:Throwable) {
            failed.add(group)
            throw error
        } finally { runningGroup=null }
    }
}
