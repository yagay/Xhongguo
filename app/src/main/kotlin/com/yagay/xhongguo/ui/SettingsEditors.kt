package com.yagay.xhongguo.ui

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
import android.widget.*
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.TimelinePreferences

/** Parameter editing is independent of navigation and row creation. */
internal class SettingsEditors(
    private val activity:Activity,private val prefs:SharedPreferences,
    private val theme:UiTheme,
    private val rawEnabled:(String)->Boolean,private val int:(String,Int)->Int,
    private val floatValue:(String,Float)->Float,
    private val actionMode:(String)->Int,private val qualityMode:()->Int,private val mode:()->Int,
    private val write:(Map<String,Any>,()->Unit)->Unit
) {
    private fun save(values:Map<String,Any>,onSaved:()->Unit={})=write(values,onSaved)
    private fun choices(title: String, labels: Array<String>, checked: Int, apply: (Int) -> Unit) {
        AlertDialog.Builder(theme.dialogContext()).setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, i -> dialog.dismiss(); apply(i) }
            .setNegativeButton("取消", null).showStyled(theme)
    }
    fun edit(item: SettingsSchema.Item) {
        when (item.kind) {
            SettingsSchema.Kind.ACTION_VISIBILITY -> choices(item.title,arrayOf("正常显示","仅隐藏数字","全部隐藏"),actionMode(item.key)) { i ->
                save(com.yagay.xhongguo.SettingsConsolidation.modeValues(item.key,i))
            }
            SettingsSchema.Kind.QUALITY_MODE -> choices(item.title,com.yagay.xhongguo.QualityModePolicy.labels.toTypedArray(),qualityMode()) {
                save(com.yagay.xhongguo.QualityModePolicy.values(it))
            }
            SettingsSchema.Kind.SPEED_MODE -> {
                val options=SettingsSchema.speedOptions
                val selected=if(!rawEnabled("default_speed"))0 else 1+(options.indices.minByOrNull { kotlin.math.abs(options[it]-floatValue("default_speed_value",1f)) } ?: 1)
                choices(item.title,arrayOf("关闭")+options.map { "${it}×" }.toTypedArray(),selected) { i ->
                    save(if(i==0)mapOf("default_speed" to false) else mapOf("default_speed" to true,"default_speed_value" to options[i-1]))
                }
            }
            SettingsSchema.Kind.DOWNLOAD_MODE -> editLimits(true)
            SettingsSchema.Kind.MODE -> choices(item.title,com.yagay.xhongguo.AppPlaybackModePolicy.labels.toTypedArray(),mode()) { i ->
                save(com.yagay.xhongguo.AppPlaybackModePolicy.values(i))
            }
            SettingsSchema.Kind.SPEED -> {
                val options = SettingsSchema.speedOptions
                val selected = options.indices.minByOrNull { kotlin.math.abs(options[it] - floatValue(item.key, 1f)) } ?: 1
                choices(item.title, options.map { "${it}×" }.toTypedArray(), selected) { i -> save(mapOf(item.key to options[i])) }
            }
            SettingsSchema.Kind.DELAY -> {
                val options = ModuleSettingsStore.EXTERNAL_RESUME_DELAYS
                val selected = options.indices.minByOrNull { kotlin.math.abs(options[it] - ModuleSettingsStore.externalResumeDelay(prefs)) } ?: 0
                choices(item.title, options.map { "${it / 1000} 秒" }.toTypedArray(), selected) { i -> save(mapOf(item.key to options[i])) }
            }
            SettingsSchema.Kind.TIMELINE_PARAMETER -> editTimelineParameter(item)
            SettingsSchema.Kind.MINI_AUDIO_THEME -> choices(item.title,arrayOf("自动跟随","始终浅色","始终深色"),int(item.key,0).coerceIn(0,2)) { save(mapOf(item.key to it)) }
            SettingsSchema.Kind.MINI_RATIO -> choices(item.title,arrayOf("自动适配","固定 9:16","裁剪填充"),int(item.key,0).coerceIn(0,2)) { save(mapOf(item.key to it)) }
            SettingsSchema.Kind.THEME -> choices(item.title, arrayOf("跟随系统", "浅色", "深色", "纯黑"), int(item.key,0)) { save(mapOf(item.key to it)) }
            SettingsSchema.Kind.DENSITY -> choices(item.title, arrayOf("标准", "紧凑"), int(item.key,0)) { save(mapOf(item.key to it)) }
            SettingsSchema.Kind.COLOR -> choosePalette(item.title)
            SettingsSchema.Kind.CUSTOM_COLOR -> editCustomColor()
            SettingsSchema.Kind.LIMITS -> editLimits()
            else -> Unit
        }
    }
    private fun choosePalette(title:String) {
        val box=theme.column().apply { setPadding(theme.dp(12),theme.dp(4),theme.dp(12),theme.dp(8)) }
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle(title).setView(box).setNegativeButton("取消",null).create()
        for(choice in UiPalette.choices) {
            val selected=choice.id==theme.paletteId
            val row=theme.row().apply {
                minimumHeight=theme.dp(48);background=theme.clickBackground(if(selected)theme.accentSoft else theme.surface)
                setPadding(theme.dp(8),theme.dp(4),theme.dp(8),theme.dp(4))
                val rgb=if(choice.id==UiPalette.CUSTOM)theme.customRgb else if(theme.dark)choice.dark else choice.light
                addView(View(activity).apply { background=theme.shape(0xFF000000.toInt() or UiPalette.readable(rgb,theme.dark),50) },LinearLayout.LayoutParams(theme.dp(28),theme.dp(28)).apply { marginEnd=theme.dp(12) })
                addView(theme.label(choice.name,15,if(selected)theme.accent else theme.text,selected),LinearLayout.LayoutParams(0,-2,1f))
                if(selected)addView(theme.label("✓",18,theme.accent,true))
                isFocusable=true;setOnClickListener {
                    dialog.dismiss()
                    if(choice.id==UiPalette.CUSTOM)editCustomColor() else save(mapOf("ui_color" to choice.id))
                }
            }
            box.addView(row)
        }
        dialog.show();UiDialogs.style(dialog,theme)
    }
    private fun editCustomColor() {
        val box=theme.column().apply { setPadding(theme.dp(20),theme.dp(8),theme.dp(20),theme.dp(8)) }
        val input=EditText(theme.dialogContext()).apply {
            setSingleLine(true);setText("#%06X".format(theme.customRgb and 0xFFFFFF));setTextColor(theme.text)
            hint="#287C68";selectAll()
        }
        box.addView(theme.label("输入六位 HEX 色值，自动适配浅色及深色对比度。",12,theme.secondary))
        box.addView(input)
        val preview=theme.label("颜色预览",14,theme.onAccent,true).apply { gravity=Gravity.CENTER;minimumHeight=theme.dp(48) }
        box.addView(preview)
        fun updatePreview() { UiPalette.parse(input.text.toString())?.let { rgb->
            val c=UiPalette.readable(rgb,theme.dark)
            preview.background=theme.shape(0xFF000000.toInt() or c,theme.controlRadius)
            preview.setTextColor(0xFF000000.toInt() or UiPalette.foreground(c))
        } }
        input.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){ updatePreview() }
            override fun afterTextChanged(s:Editable?){}
        })
        updatePreview()
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle("自定义主题颜色").setView(box)
            .setNegativeButton("取消",null).setPositiveButton("保存",null).create()
        dialog.show();UiDialogs.style(dialog,theme)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val rgb=UiPalette.parse(input.text.toString())
            if(rgb==null)input.error="请输入六位 HEX 色值"
            else save(mapOf("ui_custom_rgb" to rgb,"ui_color" to UiPalette.CUSTOM)) { if(dialog.isShowing)dialog.dismiss() }
        }
    }
    private fun editTimelineParameter(item:SettingsSchema.Item) {
        val spec=TimelinePreferences.spec(item.key)
        val initial=spec.normalize(int(spec.key,spec.default))
        if(spec.labels.isNotEmpty()) {
            choices(item.title,spec.labels.toTypedArray(),initial-spec.values.first) { save(mapOf(spec.key to it+spec.values.first)) }
            return
        }
        val box=theme.column().apply { setPadding(theme.dp(20),theme.dp(12),theme.dp(20),theme.dp(8)) }
        val value=theme.label(spec.label(initial),18,theme.text,true).apply { gravity=Gravity.CENTER }
        box.addView(value)
        val slider=SeekBar(theme.dialogContext()).apply {
            max=spec.values.last-spec.values.first
            progress=initial-spec.values.first
            progressTintList=ColorStateList.valueOf(theme.accent)
            thumbTintList=ColorStateList.valueOf(theme.accent)
            contentDescription=item.title
        }
        val preview=theme.label("00:18    ━━━━━━━━━    02:36",13,Color.WHITE).apply {
            gravity=Gravity.CENTER; minimumHeight=theme.dp(48);background=theme.shape(0xff24272b.toInt(),8)
        }
        fun updateTimelinePreview() {
            val appearance=TimelinePreferences.read { key,default -> if(key==spec.key)slider.progress+spec.values.first else int(key,default) }
            preview.textSize=appearance.font.toFloat()
            preview.typeface=android.graphics.Typeface.create(when(appearance.weight){0->"sans-serif-light";2->"sans-serif-medium";else->"sans-serif"},android.graphics.Typeface.NORMAL)
            preview.setTextColor(((appearance.opacity*255/100) shl 24) or when(appearance.color){1->0;2->0xcccccc;3->0xffe6ab;else->0xffffff})
            preview.background=theme.shape(Color.rgb(36-appearance.background/4,39-appearance.background/4,43-appearance.background/4),8)
            preview.gravity=when { appearance.horizontal<35->Gravity.START or Gravity.CENTER_VERTICAL;appearance.horizontal>65->Gravity.END or Gravity.CENTER_VERTICAL;else->Gravity.CENTER }
        }
        box.addView(preview,LinearLayout.LayoutParams(-1,-2));updateTimelinePreview()
        box.addView(slider,LinearLayout.LayoutParams(-1,-2))
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) { value.text=spec.label(p+spec.values.first);updateTimelinePreview() }
            override fun onStartTrackingTouch(bar:SeekBar) {}
            override fun onStopTrackingTouch(bar:SeekBar) {}
        })
        box.addView(theme.label(item.summary,12,theme.secondary))
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle(item.title).setView(box)
            .setNegativeButton("取消",null)
            .setNeutralButton("默认",null)
            .setPositiveButton("保存") { _,_->save(mapOf(spec.key to slider.progress+spec.values.first)) }.create()
        dialog.setOnShowListener { dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            slider.progress=spec.default-spec.values.first
        } }
        dialog.show();UiDialogs.style(dialog,theme)
    }
    private fun editLimits(combined:Boolean=false) {
        val box = theme.column().apply { setPadding(theme.dp(20), 0, theme.dp(20), 0) }
        val active=theme.checkBox().apply { text="启用自定义下载限制";setTextColor(theme.text);isChecked=rawEnabled("download_limit_unlimit") }
        if(combined)box.addView(active)
        val fields = listOf("单日最大下载集数", "单日最大下载剧数", "总缓存剧数上限").mapIndexed { i, name ->
            box.addView(theme.label(name))
            EditText(theme.dialogContext()).apply {
                inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(true)
                setText(int(SettingsSchema.limitKeys[i], 99999).toString()); box.addView(this)
            }
        }
        val dialog = AlertDialog.Builder(theme.dialogContext()).setTitle("下载限制数值")
            .setView(box).setNegativeButton("取消", null).setPositiveButton("保存", null).create()
        dialog.show();UiDialogs.style(dialog,theme)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val values = fields.map { it.text.toString().toIntOrNull() }
            if (values.any { it == null || it !in 1..999_999_999 }) {
                fields.forEachIndexed { i, field -> if (values[i] == null || values[i] !in 1..999_999_999) field.error = "请输入有效整数" }
            } else {
                val transaction=SettingsSchema.limitKeys.mapIndexed { i,key -> key to values[i]!! }.toMap() +
                    if(combined)mapOf("download_limit_unlimit" to active.isChecked) else emptyMap<String,Any>()
                save(transaction) {
                    if(dialog.isShowing)dialog.dismiss()
                    Toast.makeText(activity,"请重新启动红果使下载进程读取新设置",Toast.LENGTH_LONG).show()
                }
            }
        }
    }
}
