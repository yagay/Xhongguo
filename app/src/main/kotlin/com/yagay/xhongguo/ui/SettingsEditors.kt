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
import com.yagay.xhongguo.PlaybackSpeedPolicy

/** Parameter editing is independent of navigation and row creation. */
internal class SettingsEditors(
    private val activity:Activity,private val prefs:SharedPreferences,
    private val theme:UiTheme,
    private val rawEnabled:(String)->Boolean,private val int:(String,Int)->Int,
    private val floatValue:(String,Float)->Float,
    private val qualityMode:()->Int,private val mode:()->Int,
    private val write:(Map<String,Any>,()->Unit)->Unit,
    private val featureAllowed:(String)->Boolean={true}
) {
    private fun save(values:Map<String,Any>,onSaved:()->Unit={})=write(values,onSaved)
    private fun choices(title: String, labels: Array<String>, checked: Int, apply: (Int) -> Unit) {
        AlertDialog.Builder(theme.dialogContext()).setTitle(title)
            .setSingleChoiceItems(labels, checked) { dialog, i -> dialog.dismiss(); apply(i) }
            .setNegativeButton("取消", null).showStyled(theme)
    }
    fun edit(item: SettingsSchema.Item) {
        when (item.kind) {
            SettingsSchema.Kind.QUALITY_MODE -> editQuality(item.title)
            SettingsSchema.Kind.SPEED_MODE -> editSpeed(item.title,true)
            SettingsSchema.Kind.DOWNLOAD_MODE -> editLimits(true)
            SettingsSchema.Kind.MODE -> choices(item.title,com.yagay.xhongguo.AppPlaybackModePolicy.labels.toTypedArray(),mode()) { i ->
                save(com.yagay.xhongguo.AppPlaybackModePolicy.values(i))
            }
            SettingsSchema.Kind.SPEED -> editSpeed(item.title,false)
            SettingsSchema.Kind.DELAY -> {
                val options = ModuleSettingsStore.EXTERNAL_RESUME_DELAYS
                val selected = options.indices.minByOrNull { kotlin.math.abs(options[it] - ModuleSettingsStore.externalResumeDelay(prefs)) } ?: 0
                choices(item.title, options.map { "${it / 1000} 秒" }.toTypedArray(), selected) { i -> save(mapOf(item.key to options[i])) }
            }
            SettingsSchema.Kind.VIDEO_FILL_MODE -> choices(item.title,if(item.key==com.yagay.xhongguo.VideoFillPolicy.PORTRAIT)com.yagay.xhongguo.VideoFillPolicy.portraitLabels else com.yagay.xhongguo.VideoFillPolicy.labels,com.yagay.xhongguo.VideoFillPolicy.normalize(int(item.key,0))) { save(mapOf(item.key to it)) }
            SettingsSchema.Kind.DOUBLE_TAP_MODE -> choices(item.title,com.yagay.xhongguo.VideoGesturePolicy.labels,com.yagay.xhongguo.VideoGesturePolicy.mode(item.key,prefs.all)) { save(com.yagay.xhongguo.VideoGesturePolicy.values(item.key,it)) }
            SettingsSchema.Kind.PANEL_MODE -> choices(item.title,arrayOf("底部面板","居中面板","全屏设置"),int(item.key,0).coerceIn(0,2)) { save(mapOf(item.key to it)) }
            SettingsSchema.Kind.PANEL_DENSITY -> choices(item.title,arrayOf("跟随模块","标准","紧凑"),int(item.key,0).coerceIn(0,2)) { save(mapOf(item.key to it)) }
            SettingsSchema.Kind.PANEL_PERCENT -> editPanelPercent(item)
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
    private fun editQuality(title:String) {
        val policy=com.yagay.xhongguo.QualityModePolicy
        val playbackKey=com.yagay.xhongguo.SettingsKeys.MAX_QUALITY
        val downloadKey=com.yagay.xhongguo.SettingsKeys.DOWNLOAD_MAX_QUALITY
        val playbackAvailable=featureAllowed(playbackKey)
        val downloadAvailable=featureAllowed(downloadKey)
        val originalDownload=rawEnabled(downloadKey)
        val body=UiDialogs.content(theme)
        body.addView(theme.label("播放画质",14,theme.text,true))
        val modes=RadioGroup(theme.dialogContext()).apply { orientation=LinearLayout.VERTICAL }
        policy.labels.forEachIndexed { index,label->
            modes.addView(RadioButton(theme.dialogContext()).apply {
                id=index+1;text=label;setTextColor(theme.text)
                buttonTintList=ColorStateList.valueOf(theme.accent)
                isEnabled=playbackAvailable
                minimumHeight=theme.dp(44)
            })
        }
        modes.check(qualityMode()+1)
        body.addView(modes)
        if(!playbackAvailable)body.addView(theme.label("当前环境不支持播放画质策略，原设置保留。",12,theme.secondary))
        body.addView(theme.label("下载画质",14,theme.text,true).apply { setPadding(0,theme.dp(12),0,0) })
        val download=theme.checkBox().apply {
            text="最高下载画质";setTextColor(theme.text);isChecked=originalDownload
            isEnabled=downloadAvailable || originalDownload
        }
        body.addView(download)
        body.addView(theme.label("选择官方提供的最高可下载画质；关闭后使用官方默认下载画质。与播放画质独立。",12,theme.secondary))
        if(!downloadAvailable)body.addView(theme.label("当前环境未支持下载画质策略。",12,theme.secondary))
        AlertDialog.Builder(theme.dialogContext()).setTitle(title).setView(UiDialogs.scrollable(theme,body))
            .setNegativeButton("取消",null).setPositiveButton("保存") { _,_->
                val values=linkedMapOf<String,Any>()
                if(playbackAvailable)values.putAll(policy.values(modes.checkedRadioButtonId-1))
                if(downloadAvailable || originalDownload && !download.isChecked)values[downloadKey]=download.isChecked
                if(values.isNotEmpty())save(values)
            }.showStyled(theme)
    }
    private fun editSpeed(title:String,combined:Boolean) {
        val policy=PlaybackSpeedPolicy
        val box=UiDialogs.content(theme)
        var experimental=rawEnabled(policy.EXPERIMENTAL)
        val initial=policy.percent(policy.normalizeFor(floatValue(policy.VALUE,1f),experimental))
        var selectedMode=policy.mode(rawEnabled(policy.ENABLED),rawEnabled(policy.LOCK))
        var updating=false
        val modes=RadioGroup(theme.dialogContext()).apply { orientation=LinearLayout.VERTICAL }
        if(combined) {
            for((i,label) in policy.labels.withIndex())modes.addView(RadioButton(theme.dialogContext()).apply {
                id=i+1;text=label;setTextColor(theme.text)
                buttonTintList=ColorStateList.valueOf(theme.accent)
            })
            modes.check(selectedMode+1)
            box.addView(modes)
        }
        val experimentalToggle=theme.checkBox().apply {
            text="实验性超高倍速（最高 10×）";setTextColor(theme.text);isChecked=experimental
        }
        box.addView(experimentalToggle)
        val note=theme.label("",12,theme.secondary)
        box.addView(note)
        val input=EditText(theme.dialogContext()).apply {
            inputType=InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true);setText(policy.format(initial/100f));setTextColor(theme.text)
            hint="0.25 – "+if(experimental)"10.00" else "4.00"
        }
        val controls=theme.row().apply { gravity=Gravity.CENTER_VERTICAL }
        val minus=Button(theme.dialogContext()).apply { text="−";contentDescription="减少 0.01 倍速" }
        val plus=Button(theme.dialogContext()).apply { text="+";contentDescription="增加 0.01 倍速" }
        controls.addView(minus,LinearLayout.LayoutParams(theme.dp(48),-2))
        controls.addView(input,LinearLayout.LayoutParams(0,-2,1f))
        controls.addView(plus,LinearLayout.LayoutParams(theme.dp(48),-2))
        box.addView(controls)
        val slider=SeekBar(theme.dialogContext()).apply {
            max=policy.maxPercent(experimental)-policy.MIN_PERCENT
            progress=initial-policy.MIN_PERCENT
            contentDescription="自定义播放倍速"
            progressTintList=ColorStateList.valueOf(theme.accent)
            thumbTintList=ColorStateList.valueOf(theme.accent)
        }
        box.addView(slider)
        val buttons=mutableListOf<Button>()
        var extraRow:LinearLayout?=null
        fun parsed():Float? {
            val raw=input.text.toString().trim().replace(',','.')
            return raw.toFloatOrNull()?.takeIf { policy.validFor(it,experimental) }
        }
        fun setPercent(percent:Int) {
            val value=percent.coerceIn(policy.MIN_PERCENT,policy.maxPercent(experimental))
            updating=true
            slider.progress=value-policy.MIN_PERCENT
            input.setText(policy.format(value/100f))
            input.setSelection(input.text.length)
            input.error=null
            updating=false
        }
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,progress:Int,fromUser:Boolean) {
                if(fromUser && !updating)setPercent(progress+policy.MIN_PERCENT)
            }
            override fun onStartTrackingTouch(bar:SeekBar) {}
            override fun onStopTrackingTouch(bar:SeekBar) {}
        })
        input.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {
                if(updating)return
                parsed()?.let { slider.progress=policy.percent(it)-policy.MIN_PERCENT;input.error=null }
            }
            override fun afterTextChanged(s:Editable?) {}
        })
        minus.setOnClickListener { setPercent((parsed()?.let(policy::percent) ?: (slider.progress+policy.MIN_PERCENT))-1) }
        plus.setOnClickListener { setPercent((parsed()?.let(policy::percent) ?: (slider.progress+policy.MIN_PERCENT))+1) }
        for(group in (policy.presets+policy.experimentalPresets).chunked(4)) {
            val row=theme.row()
            for(value in group) {
                val button=Button(theme.dialogContext()).apply {
                    text=policy.format(value)+"×";isAllCaps=false
                    setPadding(0,0,0,0);setMinWidth(0);minimumWidth=0
                    setOnClickListener { setPercent(policy.percent(value)) }
                }
                buttons.add(button)
                row.addView(button,LinearLayout.LayoutParams(0,-2,1f))
            }
            if(group==policy.experimentalPresets)extraRow=row
            box.addView(row)
        }
        fun updateMode() {
            val active=!combined || selectedMode!=0
            input.isEnabled=active;minus.isEnabled=active;plus.isEnabled=active;slider.isEnabled=active
            buttons.forEach { it.isEnabled=active }
            experimentalToggle.isEnabled=active
            extraRow?.visibility=if(experimental)View.VISIBLE else View.GONE
            val range=if(experimental)"0.25×–10.00×；4×以上可能不支持、跳帧或无声。" else "0.25×–4.00×，精度 0.01×。"
            note.text=range+"\n"+if(!combined)"" else when(selectedMode) {
                0->"由官方播放器控制倍速；保留自定义数值。"
                1->"每个已确认的播放会话应用一次，允许播放中手动修改。"
                else->if(experimental)"超高倍速仅尝试一次；不反复强制覆盖官方值。" else "常规倍速阻止官方覆盖；长按加速也可能被锁定。"
            }
        }
        experimentalToggle.setOnCheckedChangeListener { _,checked->
            val old=parsed()?.let(policy::percent) ?: (slider.progress+policy.MIN_PERCENT)
            experimental=checked
            slider.max=policy.maxPercent(experimental)-policy.MIN_PERCENT
            input.hint="0.25 – "+if(experimental)"10.00" else "4.00"
            setPercent(old);updateMode()
        }
        modes.setOnCheckedChangeListener { _,id->selectedMode=(id-1).coerceIn(0,2);updateMode() }
        updateMode()
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle(title)
            .setView(UiDialogs.scrollable(theme,box)).setNegativeButton("取消",null)
            .setPositiveButton("保存",null).create()
        dialog.show();UiDialogs.style(dialog,theme)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val value=parsed()
            if(combined && selectedMode==0) {
                save(policy.values(0,initial/100f,experimental)) { if(dialog.isShowing)dialog.dismiss() }
            } else if(value==null)input.error="请输入 0.25 至 "+if(experimental)"10.00" else "4.00"
            else {
                val values=if(combined)policy.values(selectedMode,value,experimental) else mapOf(policy.VALUE to policy.normalizeFor(value,experimental),policy.EXPERIMENTAL to experimental)
                save(values) { if(dialog.isShowing)dialog.dismiss() }
            }
        }
    }
    private fun choosePalette(title:String) {
        val box=UiDialogs.content(theme)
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
        val box=UiDialogs.content(theme)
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
    private fun editPanelPercent(item:SettingsSchema.Item) {
        val min=if(item.key==com.yagay.xhongguo.PanelPreferences.HEIGHT)30 else 0
        val max=if(min==30)100 else 80
        val fallback=com.yagay.xhongguo.SettingsRegistry.defaultInt(item.key)
        val initial=int(item.key,fallback).coerceIn(min,max)
        val body=UiDialogs.content(theme)
        val value=theme.label(initial.toString()+"%",18,theme.text,true)
        val slider=SeekBar(theme.dialogContext()).apply { this.max=max-min;progress=initial-min;contentDescription=item.title }
        body.addView(value);body.addView(slider)
        slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean){value.text=(p+min).toString()+"%"}
            override fun onStartTrackingTouch(bar:SeekBar){}
            override fun onStopTrackingTouch(bar:SeekBar){}
        })
        AlertDialog.Builder(theme.dialogContext()).setTitle(item.title).setView(body).setNegativeButton("取消",null)
            .setNeutralButton("恢复默认"){ _,_->save(mapOf(item.key to fallback)) }
            .setPositiveButton("保存"){ _,_->save(mapOf(item.key to slider.progress+min)) }.showStyled(theme)
    }
    private fun editTimelineParameter(item:SettingsSchema.Item) {
        val specs=TimelinePreferences.specs
        val draft=specs.associate { it.key to it.normalize(int(it.key,it.default)) }.toMutableMap()
        val box=UiDialogs.content(theme)
        val preview=TimelinePreviewView(theme.context).apply {
            background=theme.shape(0xff30343a.toInt(),8)
        }
        val previewNote=theme.label("",12,theme.secondary).apply {
            setPadding(theme.dp(10),theme.dp(4),theme.dp(10),theme.dp(4))
        }
        var playing=draft["timeline_timing"]!=2
        fun updatePreview() {
            val a=TimelinePreferences.read { key,default->draft[key] ?: default }
            preview.update(a,playing)
            previewNote.text="模拟原生进度条 · "+TimelinePreferences.spec("timeline_timing").label(a.timing)+
                " · "+if(TimelinePreferences.visible(a.timing,playing))"时间可见" else "时间隐藏"
        }
        val previewSection=SettingsSectionRenderer(theme).create(box,"效果预览","display",false).body
        previewSection.addView(preview,LinearLayout.LayoutParams(-1,theme.dp(56)).apply {
            setMargins(theme.dp(8),theme.dp(4),theme.dp(8),0)
        })
        val states=theme.row()
        val play=theme.textAction("播放中") { playing=true;updatePreview() }
        val pause=theme.textAction("已暂停") { playing=false;updatePreview() }
        states.addView(play,LinearLayout.LayoutParams(0,-2,1f));states.addView(pause,LinearLayout.LayoutParams(0,-2,1f))
        previewSection.addView(states);previewSection.addView(previewNote)
        val resets=mutableListOf<()->Unit>()
        val readControls=mutableListOf<()->Unit>()
        val sections=SettingsSectionRenderer(theme)
        val blocks=specs.groupBy { SettingsModel.timelineSection(it.key) }.keys.associateWith { sections.create(box,it,expanded=false).body }
        for(spec in specs) {
            val target=blocks.getValue(SettingsModel.timelineSection(spec.key))
            val line=theme.row().apply { setPadding(theme.dp(10),0,theme.dp(10),0) }
            line.addView(theme.label(spec.title,14,theme.text,true),LinearLayout.LayoutParams(0,-2,1f))
            val value=theme.label(spec.label(draft.getValue(spec.key)),13,theme.secondary)
            line.addView(value)
            target.addView(line,LinearLayout.LayoutParams(-1,-2).apply { topMargin=theme.dp(8) })
            if(spec.labels.isNotEmpty()) {
                val options=Spinner(theme.dialogContext())
                options.adapter=ArrayAdapter(theme.dialogContext(),android.R.layout.simple_spinner_item,spec.labels).apply {
                    setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                options.setSelection(spec.optionValues.indexOf(draft.getValue(spec.key)).coerceAtLeast(0))
                options.contentDescription=spec.title
                options.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) {
                        draft[spec.key]=spec.optionValues[position]
                        value.text=spec.label(draft.getValue(spec.key));updatePreview()
                    }
                    override fun onNothingSelected(parent:AdapterView<*>?)=Unit
                }
                resets.add { options.setSelection(spec.optionValues.indexOf(spec.default).coerceAtLeast(0));value.text=spec.label(spec.default) }
                readControls.add { draft[spec.key]=spec.optionValues.getOrElse(options.selectedItemPosition) { spec.default } }
                target.addView(options,LinearLayout.LayoutParams(-1,theme.dp(48)).apply { marginStart=theme.dp(8);marginEnd=theme.dp(8) })
                continue
            }
            val slider=SeekBar(theme.dialogContext()).apply {
                max=spec.values.last-spec.values.first
                progress=draft.getValue(spec.key)-spec.values.first
                progressTintList=ColorStateList.valueOf(theme.accent)
                thumbTintList=ColorStateList.valueOf(theme.accent)
                contentDescription=spec.title
            }
            resets.add { slider.progress=spec.default-spec.values.first;value.text=spec.label(spec.default) }
            readControls.add { draft[spec.key]=slider.progress+spec.values.first }
            slider.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar:SeekBar,p:Int,fromUser:Boolean) {
                    draft[spec.key]=p+spec.values.first
                    value.text=spec.label(draft.getValue(spec.key));updatePreview()
                }
                override fun onStartTrackingTouch(bar:SeekBar) {}
                override fun onStopTrackingTouch(bar:SeekBar) {}
            })
            target.addView(slider,LinearLayout.LayoutParams(-1,-2).apply { marginStart=theme.dp(8);marginEnd=theme.dp(8) })
        }
        updatePreview()
        val dialog=AlertDialog.Builder(theme.dialogContext()).setTitle("时间样式")
            .setView(UiDialogs.scrollable(theme,box)).setNegativeButton("取消",null)
            .setNeutralButton("默认",null).setPositiveButton("保存",null).create()
        dialog.show();UiDialogs.style(dialog,theme)
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
            specs.forEach { draft[it.key]=it.default }
            resets.forEach { it() }
            playing=true;updatePreview()
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            readControls.forEach { it() }
            val changes=draft.filter { (key,value)->value!=int(key,TimelinePreferences.spec(key).default) }
            if(changes.isEmpty())dialog.dismiss()
            else save(changes) { if(dialog.isShowing)dialog.dismiss() }
        }
    }
    private fun editLimits(combined:Boolean=false) {
        val box = UiDialogs.content(theme)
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
