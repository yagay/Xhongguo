package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.hooks.RuntimeSettingsDelta.Group

/** UI and playback reconciliation share the ordered settings executor. Each
 * group retains its last successful snapshot so a retry keeps its old delta. */
internal class RuntimeSettingsReconciliation {
    private val order=listOf(Group.CLEANUP,Group.PRESENTATION,Group.WINDOW,Group.NOTIFICATION,Group.QUALITY,Group.SPEED)
    private val execution=SettingsExecutionCore(order)
    private val reconciled=mutableMapOf<Group,Map<String,*>>()
    private var runningGroup:Group?=null

    fun hasPending()=execution.hasPending()

    fun seed(snapshot:Map<String,*>) {
        for(group in order)reconciled.putIfAbsent(group,snapshot)
    }

    fun apply(snapshot:Map<String,*>,force:Boolean=false,
              reconcile:(Group,Map<String,*>?,Set<String>)->Unit,failed:(Group,Throwable)->Unit) {
        fun delta(group:Group):Set<String> {
            val before=reconciled[group]
            val keys=if(before==null)emptySet() else RuntimeSettingsDelta.changed(before,snapshot)
            return if(force || before==null)keys+"master_on" else keys
        }
        val requested=order.filterTo(linkedSetOf()) { force || it==runningGroup || it in RuntimeSettingsDelta.groups(delta(it)) }
        execution.apply(requested,{ group->
            runningGroup=group
            try {
                reconcile(group,reconciled[group],delta(group))
                reconciled[group]=snapshot
            } finally { runningGroup=null }
        },failed)
    }
}
