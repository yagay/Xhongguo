package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsKeys

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.content.Context
import android.widget.*
import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.FeatureAvailabilityRegistry
import com.yagay.xhongguo.FeatureAvailabilityPolicy
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.TimelinePreferences
import com.yagay.xhongguo.hooks.RuntimeSettingsValues

/** Serializes preference writes independently of the view lifecycle. */
internal class SettingsActions(
    private val activity:Activity,private val write:(Map<String,Any>)->Boolean,
    private val allowed:(String)->Boolean,private val refresh:()->Unit,
    private val refreshBindings:()->Unit
) {
    var saving=false
        private set
    private val pendingWrites=linkedMapOf<String,Any>()
    private val pendingSaved=ArrayList<()->Unit>()
    fun set(values: Map<String, Any>, onSaved: () -> Unit = {}) {
        if (values.any { (key, value) -> value == true && !allowed(key) }) {
            Toast.makeText(activity, "当前客户端不支持此功能", Toast.LENGTH_SHORT).show()
            refresh()
            return
        }
        if(values.isEmpty()) { onSaved();return }
        pendingWrites.putAll(values)
        pendingSaved.add(onSaved)
        flushWrites()
    }
    private fun flushWrites() {
        if(saving || pendingWrites.isEmpty())return
        val transaction=pendingWrites.toMap()
        val callbacks=pendingSaved.toList()
        pendingWrites.clear();pendingSaved.clear()
        saving=true
        if(!activity.isDestroyed && !activity.isFinishing)refreshBindings()
        com.yagay.xhongguo.SettingsWriteDispatcher.submit({ write(transaction) }) { ok ->
            saving=false
            try {
                if(!activity.isDestroyed && !activity.isFinishing) {
                    refresh()
                    if(ok)callbacks.forEach { callback->runCatching(callback) }
                    else Toast.makeText(activity,"保存或同步失败，请检查当前设置",Toast.LENGTH_LONG).show()
                }
            } finally {
                // Persist queued edits even if the settings Activity was closed.
                flushWrites()
            }
        }
    }

}
