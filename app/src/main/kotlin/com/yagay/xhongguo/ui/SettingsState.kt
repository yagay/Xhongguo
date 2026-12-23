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

/** Single snapshot for rendering, dependency checks and saved-value interpretation. */
internal class SettingsState(private val activity:Activity,private val prefs:SharedPreferences) {
    var revision=RuntimeSettingsValues(prefs.all).also { com.yagay.xhongguo.HomeCategoryPolicy.remember(it.keys);com.yagay.xhongguo.OfficialSettingsCleanupPolicy.remember(it.keys);com.yagay.xhongguo.VideoMenuPolicy.remember(it.keys) }
        private set
    var availability=FeatureAvailabilityRegistry.forUi(activity)
        private set
    fun reload():Boolean {
        val next=RuntimeSettingsValues(prefs.all)
        com.yagay.xhongguo.MineMenuPolicy.remember(next.keys)
        com.yagay.xhongguo.HomeCategoryPolicy.remember(next.keys)
        com.yagay.xhongguo.OfficialSettingsCleanupPolicy.remember(next.keys)
        com.yagay.xhongguo.VideoMenuPolicy.remember(next.keys)
        val features=FeatureAvailabilityRegistry.forUi(activity)
        val changed=revision!=next || availability!=features
        revision=next;availability=features
        return changed
    }
    fun rawEnabled(key:String)=if(key==PlayerControlPolicy.NAVIGATION_MASTER)revision.navigationEnabled() else revision.getBoolean(key,SettingsCatalog.definition(key).defaultEnabled)
    fun enabled(key: String): Boolean = when(key) {
        com.yagay.xhongguo.SettingsConsolidation.MALL -> com.yagay.xhongguo.SettingsConsolidation.mallDisabled(revision.navigationEnabled(),::rawEnabled)
        com.yagay.xhongguo.SettingsConsolidation.timer -> rawEnabled(key) || rawEnabled(com.yagay.xhongguo.SettingsConsolidation.timerAlias)
        com.yagay.xhongguo.SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.HOME),
        com.yagay.xhongguo.SettingsConsolidation.progressKey(PlayerControlPolicy.Scope.SERIES) -> rawEnabled(key) || rawEnabled(SettingsKeys.LEGACY_HIDE_PROGRESS)
        else -> rawEnabled(key)
    }
    fun switchValues(key:String,value:Boolean):Map<String,Any> =
        if(key in PlayerControlPolicy.Scope.entries.map(com.yagay.xhongguo.SettingsConsolidation::progressKey))
            com.yagay.xhongguo.SettingsConsolidation.progressValues(key,value,rawEnabled(SettingsKeys.LEGACY_HIDE_PROGRESS))
        else com.yagay.xhongguo.SettingsConsolidation.booleanValues(key,value)
    fun int(key: String, fallback: Int = 0) = revision.getInt(key, fallback)
    private fun evidence(key:String)=availability[key] ?: availability[FeatureAvailabilityPolicy.key(key)]?.let(FeatureAvailabilityPolicy::inherited)
        ?: FeatureAvailabilityPolicy.Evidence(FeatureAvailabilityPolicy.State.UNKNOWN,"尚未检测")
    private fun rowEvidence(key:String)=if(key==SettingsKeys.MAX_QUALITY)
        FeatureAvailabilityPolicy.aggregate(listOf(evidence(key),evidence(SettingsKeys.DOWNLOAD_MAX_QUALITY))) else evidence(key)
    fun featureAllowed(key:String)=evidence(key).state!=FeatureAvailabilityPolicy.State.UNSUPPORTED
    fun state(key: String)=rowEvidence(key).state
    fun allowed(key: String) = state(key) != FeatureAvailabilityPolicy.State.UNSUPPORTED
    // Availability and dependencies affect interaction, never visibility.
    fun dependencyReady(item: SettingsSchema.Item): Boolean =
        item.parents.all { enabled(it) && allowed(it) } &&
            (item.key !in setOf("continuity_protect_unknown_pause","continuity_protect_unknown_stop") || mode()!=0) &&
            SettingsGroups.modeRelevant(item.key,mode(),rawEnabled("mini_fallback_bar")) &&
            (item.key==com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE || item.key !in com.yagay.xhongguo.DanmakuMenuPolicy.keys || !rawEnabled(com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE)) &&
            (item.key != "restore_controls_pause" || listOf(SettingsKeys.LEGACY_CLEAR_SCREEN, SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR, SettingsKeys.LEGACY_HIDE_PROGRESS, PlayerControlPolicy.MASTER).any { enabled(it) && allowed(it) })
    fun configured(item:SettingsSchema.Item):Boolean=when(item.kind) {
        SettingsSchema.Kind.SWITCH -> enabled(item.key)
        SettingsSchema.Kind.MODE -> mode()!=0
        SettingsSchema.Kind.QUALITY_MODE -> qualityMode()!=0 || rawEnabled(SettingsKeys.DOWNLOAD_MAX_QUALITY)
        SettingsSchema.Kind.VIDEO_FILL_MODE -> com.yagay.xhongguo.VideoFillPolicy.normalize(int(item.key))!=0
        SettingsSchema.Kind.DOUBLE_TAP_MODE -> doubleTapMode(item.key)!=0
        SettingsSchema.Kind.SPEED_MODE -> rawEnabled("default_speed")
        SettingsSchema.Kind.DOWNLOAD_MODE -> rawEnabled("download_limit_unlimit")
        else -> true
    }
    fun featureStatus(item:SettingsSchema.Item)=com.yagay.xhongguo.SettingsFeaturePolicy.status(
        item.key,configured(item),rawEnabled("master_on"),dependencyReady(item),state(item.key),
        com.yagay.xhongguo.SettingsFeaturePolicy.conflict(item.key,::rawEnabled),
        SettingsCatalog.definition(item.key).restartRequired)
    fun description(item: SettingsSchema.Item): String {
        val status = rowEvidence(item.key)
        return listOf(item.summary,item.note,featureStatus(item).message,
            if (item.key in FeatureAvailabilityPolicy.experimental) "实验功能" else "",
            if (!dependencyReady(item)) when {
                item.key in SettingsCatalog.progressKeys -> "需开启播放器控件隐藏总开关；原设置保留"
                item.key in com.yagay.xhongguo.DanmakuMenuPolicy.keys && item.key!=com.yagay.xhongguo.DanmakuMenuPolicy.DISABLE -> "弹幕点击菜单已禁用；原设置保留"
                item.key in setOf("mini_window_ratio","mini_fallback_bar","mini_audio_bar_theme","continuity_protect_unknown_pause","continuity_protect_unknown_stop") -> "当前持续播放模式不适用；原设置保留"
                else -> "需开启上级功能；原设置保留"
            } else "",

            when (status?.state) {
                FeatureAvailabilityPolicy.State.UNSUPPORTED -> status.reason
                FeatureAvailabilityPolicy.State.PARTIAL -> "部分适配 · 实际效果待验证"
                FeatureAvailabilityPolicy.State.UNKNOWN -> "尚未检测"
                else -> ""
            }).filter { it.isNotBlank() }.distinct().joinToString("\n")
    }
    fun displayValue(item: SettingsSchema.Item): String = when(item.kind) {
        SettingsSchema.Kind.VIDEO_FILL_MODE -> com.yagay.xhongguo.VideoFillPolicy.labels[com.yagay.xhongguo.VideoFillPolicy.normalize(int(item.key))]
        SettingsSchema.Kind.DOUBLE_TAP_MODE -> com.yagay.xhongguo.VideoGesturePolicy.labels[doubleTapMode(item.key)]
        SettingsSchema.Kind.PANEL_MODE -> arrayOf("底部面板","居中面板","全屏设置")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.PANEL_DENSITY -> arrayOf("跟随模块","标准","紧凑")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.PANEL_PERCENT -> int(item.key,com.yagay.xhongguo.SettingsRegistry.defaultInt(item.key)).toString()+"%"
        SettingsSchema.Kind.MODE -> com.yagay.xhongguo.AppPlaybackModePolicy.labels[mode()]
        SettingsSchema.Kind.SPEED -> com.yagay.xhongguo.PlaybackSpeedPolicy.format(revision.getFloat(item.key,1f))+"×"
        SettingsSchema.Kind.QUALITY_MODE -> com.yagay.xhongguo.QualityModePolicy.labels[qualityMode()]+ "\n下载："+(if(rawEnabled(SettingsKeys.DOWNLOAD_MAX_QUALITY))"最高" else "默认")
        SettingsSchema.Kind.SPEED_MODE -> if(rawEnabled("default_speed")) com.yagay.xhongguo.PlaybackSpeedPolicy.format(com.yagay.xhongguo.PlaybackSpeedPolicy.normalizeFor(revision.getFloat("default_speed_value",1f),rawEnabled(com.yagay.xhongguo.PlaybackSpeedPolicy.EXPERIMENTAL)))+"× · "+(if(rawEnabled(com.yagay.xhongguo.PlaybackSpeedPolicy.LOCK))"锁定" else "默认") else "跟随官方"
        SettingsSchema.Kind.DOWNLOAD_MODE -> if(rawEnabled("download_limit_unlimit")) "自定义" else "关闭"
        SettingsSchema.Kind.TIMELINE_PARAMETER -> TimelinePreferences.spec(item.key).let { it.label(int(it.key,it.default)) }
        SettingsSchema.Kind.MINI_AUDIO_THEME -> arrayOf("自动跟随","始终浅色","始终深色")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.MINI_RATIO -> arrayOf("自动适配","固定 9:16","裁剪填充")[int(item.key).coerceIn(0,2)]
        SettingsSchema.Kind.DELAY -> "${ModuleSettingsStore.externalResumeDelay(prefs)/1000.0} 秒"
        SettingsSchema.Kind.THEME -> arrayOf("跟随系统","浅色","深色","纯黑")[int(item.key).coerceIn(0,3)]
        SettingsSchema.Kind.DENSITY -> arrayOf("标准","紧凑")[int(item.key).coerceIn(0,1)]
        SettingsSchema.Kind.COLOR -> UiPalette.choice(int(item.key,UiPalette.DEFAULT)).name
        SettingsSchema.Kind.CUSTOM_COLOR -> "#%06X".format(int(item.key,UiPalette.DEFAULT_RGB) and 0xFFFFFF)
        else -> "设置"
    }
    fun doubleTapMode(key:String)=revision.doubleTapMode(key)
    fun qualityMode()=com.yagay.xhongguo.QualityModePolicy.read(true,rawEnabled(SettingsKeys.MAX_QUALITY),
        revision.getBoolean(SettingsKeys.QUALITY_SMOOTH,false),revision.getBoolean(SettingsKeys.QUALITY_BALANCED,false))
    fun mode()=com.yagay.xhongguo.AppPlaybackModePolicy.read(
        enabled("in_app_continuous_playback"),
        rawEnabled("in_app_audio_bar"),enabled("in_app_mini_player"))

    fun relevant(item:SettingsSchema.Item,forced:String?)=item.key==forced ||
        (SettingsGroups.modeRelevant(item.key,mode(),rawEnabled("mini_fallback_bar")) &&
            (item.key!="ui_custom_rgb" || int("ui_color",UiPalette.DEFAULT)==UiPalette.CUSTOM) &&
            (!SettingsRowPolicy.hideWhenParentOff(item) || dependencyReady(item)))
}
