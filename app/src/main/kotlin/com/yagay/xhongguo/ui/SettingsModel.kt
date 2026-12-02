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

/** Canonical UI descriptors: runtime keys and eligibility are never rewritten. */
internal object SettingsModel {
    data class Row(val item:SettingsSchema.Item,val role:SettingsRowPolicy.Role,val compact:Boolean)
    fun row(item:SettingsSchema.Item,compact:Boolean=false)=Row(item,SettingsRowPolicy.role(item,SettingsSchema.visibleItems),compact)
    data class Page(val items:List<SettingsSchema.Item>,val groups:List<SettingsGroups.Group>)
    fun page(page:SettingsCatalog.Page,scope:PlayerControlPolicy.Scope):Page {
        val items=SettingsSchema.visibleItems.filter { it.page==page }
        return Page(items,SettingsGroups.groups(page,scope,items))
    }
    fun hideInGroup(item:SettingsSchema.Item)=item.key in PlayerControlPolicy.navigationKeys ||
        item.key in com.yagay.xhongguo.MineMenuPolicy.shortcuts && item.key !in AdCleanupPolicy.minePromotionKeys ||
        item.key in com.yagay.xhongguo.MineMenuPolicy.drawer ||
        item.key in VideoMenuPolicy.keys || item.key in com.yagay.xhongguo.DanmakuMenuPolicy.keys && item.key!=com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE
}
