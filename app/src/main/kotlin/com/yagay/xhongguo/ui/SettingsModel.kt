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
    fun page(page:SettingsCatalog.Page,scope:PlayerControlPolicy.Scope,visible:List<SettingsSchema.Item> = SettingsSchema.visibleItems):Page {
        val items=visible.filter { it.page==page }
        return Page(items,SettingsGroups.groups(page,scope,items))
    }
    data class Subsection(val title:String,val icon:String?,val items:List<SettingsSchema.Item>)
    fun subsectionIcon(title:String):String?=when(title) {
        "其他应用音频","音频焦点","通话" -> "audio"
        "页面进度条","画面显示" -> "display"
        "旧版兼容","播放方式","播放保护" -> "layers"
        "播放设置","播放模式" -> "play"
        "弹幕与互动","内容操作" -> "grid"
        "导航清理" -> "panel-bottom"
        "商城功能" -> "grid"
        "配置复制" -> "copy"
        "快捷预设" -> "tune"
        else -> null
    }
    fun subsections(group:SettingsGroups.Group,items:List<SettingsSchema.Item>):List<Subsection> =
        items.groupBy { SettingsGroups.subsection(group,it) }.map { (title,entries)->
            val masters=entries.filter { SettingsGroups.isGroupMaster(it,group.items) }
            Subsection(title,subsectionIcon(title),masters+entries.filterNot { it in masters })
        }
    fun timelineSection(key:String):String=when(key) {
        "timeline_horizontal","timeline_font" -> "位置与大小"
        "timeline_timing" -> "显示时机"
        else -> "文字外观"
    }
    fun hideInGroup(item:SettingsSchema.Item)=!SettingsGroups.independentTail(item) &&
        item.key !in SettingsCatalog.progressKeys &&
        (SettingsGroups.compact(item) || item.kind==SettingsSchema.Kind.ACTION_VISIBILITY)
    fun expansionChanges(current:Set<String>,next:String?):Set<String> =
        current.filter { it!=next }.toSet() + listOfNotNull(next).filter { it !in current }
}
