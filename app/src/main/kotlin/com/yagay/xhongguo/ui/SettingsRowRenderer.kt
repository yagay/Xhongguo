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

/** View creation and binding is independent of page navigation and persistence. */
internal class SettingsRowRenderer(private val theme:UiTheme,private val state:SettingsState,
    private val saving:()->Boolean,private val updating:()->Boolean,
    private val write:(Map<String,Any>)->Unit,private val edit:(SettingsSchema.Item)->Unit) {
    private val components=UiComponents(theme)
    data class BoundRow(val view:View,val container:LinearLayout,val update:()->Unit)
    fun create(parent:LinearLayout,model:SettingsModel.Row,nested:Boolean=false):BoundRow {
        val item=model.item
        val compact=model.compact
        val wrapper=theme.column()
        components.divider(wrapper,compact)
        val stack=theme.metricsStacked
        val role=model.role
        val row=components.settingRow(role,nested,stack)
        val controls=if(stack)theme.row().apply { gravity=Gravity.END or Gravity.CENTER_VERTICAL } else row
        val labels=components.labels(item.title,bold=role==SettingsRowPolicy.Role.MASTER)
        val detail=theme.label("",theme.metrics.bodyText,theme.secondary)
        labels.addView(detail)
        row.addView(labels,if(stack)LinearLayout.LayoutParams(-1,-2) else LinearLayout.LayoutParams(0,-2,1f))
        if(stack)row.addView(controls,LinearLayout.LayoutParams(-1,-2))
        val status=components.settingValue().apply { if(!stack)maxWidth=theme.dp(140) }
        controls.addView(status,LinearLayout.LayoutParams(-2,-2).apply { marginStart=theme.dp(5) })
        val control: CompoundButton? = if (item.kind == SettingsSchema.Kind.SWITCH) {
            val button = if (role==SettingsRowPolicy.Role.CLEANUP || compact) theme.checkBox() else theme.toggle()
            button.contentDescription=item.title; button.minimumHeight=theme.dp(48)
            controls.addView(button,LinearLayout.LayoutParams(-2,-2))
            button.setOnCheckedChangeListener { _, checked ->
                if (!updating() && !saving() && state.allowed(item.key) && state.dependencyReady(item)) {
                    write(state.switchValues(item.key,checked))
                }
            }
            row.setOnClickListener { if (button.isEnabled) button.isChecked=!button.isChecked }
            button
        } else {
            row.setOnClickListener { if (!saving() && state.allowed(item.key) && state.dependencyReady(item)) edit(item) }
            null
        }
        fun explain() {
            AlertDialog.Builder(theme.dialogContext()).setTitle(item.title)
                .setMessage(state.description(item)).setPositiveButton("关闭",null).showStyled(theme)
        }
        row.setOnLongClickListener { explain();true }
        if(SettingsRowPolicy.showInfo(role))controls.addView(
            components.iconButton("info",item.title+"的说明") { explain() },
            LinearLayout.LayoutParams(theme.dp(48),theme.dp(48)))
        var previousStyle:Pair<Boolean,Boolean>?=null
        var previousClickable:Boolean?=null
        val update = {
            val supported=state.allowed(item.key)
            val ready=supported && state.dependencyReady(item)
            val shortDetail=if(!supported)"当前版本不支持" else if(!ready)"" else listOf(if(SettingsRowPolicy.showSummary(role))item.summary else "",if(state.state(item.key)==FeatureAvailabilityPolicy.State.PARTIAL)"部分适配 · 待验证" else "").filter { it.isNotBlank() }.joinToString("\n")
            if(detail.text.toString()!=shortDetail)detail.text=shortDetail
            val detailVisibility=if(shortDetail.isBlank())View.GONE else View.VISIBLE
            if(detail.visibility!=detailVisibility)detail.visibility=detailVisibility
            val modified=when(item.kind) {
                SettingsSchema.Kind.ACTION_VISIBILITY -> state.actionMode(item.key)!=0
                SettingsSchema.Kind.QUALITY_MODE -> state.qualityMode()!=0
                SettingsSchema.Kind.SPEED_MODE -> state.rawEnabled("default_speed")
                SettingsSchema.Kind.DOWNLOAD_MODE -> state.rawEnabled("download_limit_unlimit")
                else -> false
            }
            val label=if(control!=null)"" else if(!supported)"不支持" else if(!ready)"未启用上级" else state.displayValue(item)+"  ›"
            if(status.text.toString()!=label)status.text=label
            val style=modified to ready
            if(previousStyle!=style) {
                previousStyle=style
                status.background=null
                status.setTextColor(if(modified && ready)theme.accent else theme.secondary)
            }
            val clickable=control==null && ready && !saving()
            if(previousClickable!=clickable) {
                previousClickable=clickable
                status.setOnClickListener(if(clickable)View.OnClickListener { edit(item) } else null)
                status.isClickable=clickable
                status.isFocusable=clickable
            }
            val visibility=if(label.isEmpty())View.GONE else View.VISIBLE
            if(status.visibility!=visibility)status.visibility=visibility
            val alpha=if(ready)1f else .85f
            if(labels.alpha!=alpha)labels.alpha=alpha
            row.isClickable=ready && !saving()
            row.stateDescription=if(!supported)"当前版本不支持" else if(!ready)"需满足上级条件；原设置保留" else null
            control?.let { 
                val active=ready && !saving()
                if(it.isEnabled!=active)it.isEnabled=active
                val checked=state.enabled(item.key)
                if(it.isChecked!=checked)it.isChecked=checked
            }
            Unit
        }
        wrapper.addView(row)
        parent.addView(wrapper)
        return BoundRow(row,wrapper,update)
    }

}
