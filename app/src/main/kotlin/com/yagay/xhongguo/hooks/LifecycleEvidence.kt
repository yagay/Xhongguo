package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.ActivityManager
import android.content.Context

/** Fresh evidence only; no time-based caching across task transitions. */
internal object LifecycleEvidence {
    fun importance():Int {
        val info=ActivityManager.RunningAppProcessInfo()
        return runCatching { ActivityManager.getMyMemoryState(info);info.importance }.getOrDefault(-1)
    }
    fun taskVisible(activity:Activity):Boolean?=runCatching {
        val manager=activity.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        manager?.appTasks?.firstOrNull { it.taskInfo.taskId==activity.taskId }?.taskInfo?.isVisible
    }.getOrNull()
    fun processHidden(importance:Int)=importance>ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
    fun taskHidden(visible:Boolean?,importance:Int,focused:Boolean)=
        visible==false || (visible==null && processHidden(importance) && !focused)
}
