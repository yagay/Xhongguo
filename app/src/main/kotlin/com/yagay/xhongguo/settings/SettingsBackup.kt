package com.yagay.xhongguo

import android.app.Activity
import android.content.Intent
import android.net.Uri
import org.json.JSONObject

/** Portable, allowlisted preferences only. No account, media URLs or credentials. */
internal object SettingsBackup {
    const val EXPORT = 0x7101
    const val IMPORT = 0x7102
    private const val MAX_BYTES = 65536

    fun choose(activity: Activity, restore: Boolean) {
        val intent = Intent(if (restore) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            if (!restore) putExtra(Intent.EXTRA_TITLE, "Xhongguo-settings.json")
        }
        activity.startActivityForResult(intent, if (restore) IMPORT else EXPORT)
    }

    fun export(activity: Activity, uri: Uri) {
        val prefs = ModuleSettingsStore.prefs(activity)
        val values = JSONObject()
        for((key,value) in SettingsTransaction.snapshot(prefs.all))values.put(key,value)
        val data = JSONObject().put("schema", 1).put("settings", values).toString(2)
        activity.contentResolver.openOutputStream(uri, "w")?.use {
            it.write(data.toByteArray(Charsets.UTF_8))
        } ?: error("无法打开备份文件")
    }

    fun read(activity: Activity, uri: Uri): Map<String, Any> {
        val data = activity.contentResolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(out.size() + count <= MAX_BYTES) { "备份文件过大" }
                out.write(buffer, 0, count)
            }
            out.toString("UTF-8")
        } ?: error("无法打开备份文件")
        val json = JSONObject(data)
        require(json.optInt("schema") == 1) { "不支持的备份版本" }
        val values = json.getJSONObject("settings")
        val result = linkedMapOf<String, Any>()
        val allowed=values.keys().asSequence().filter(SettingsTransaction::known).toList()
        require(allowed.count(MineMenuPolicy::isShortcutKey)<=100 &&
            allowed.count(MineMenuPolicy::isDynamicKey)<=500) { "动态菜单设置过多" }
        for(key in allowed) {
            result[key]=requireNotNull(SettingsTransaction.backupValue(key,values.get(key))) { "无效设置: $key" }
        }
        val plan=requireNotNull(SettingsTransaction.plan(emptyMap<String,Any>(),result,SettingsTransaction.Mode.RESTORE)) { "无效备份" }
        return plan.writes
    }
    data class Change(val page:SettingsCatalog.Page,val name:String,val before:String,val after:String)
    fun changes(activity:Activity,values:Map<String,Any>):List<Change> {
        val current = ModuleSettingsStore.prefs(activity).all
        val before=com.yagay.xhongguo.hooks.RuntimeSettingsValues(current)
        val after=com.yagay.xhongguo.hooks.RuntimeSettingsValues(values)
        val items=com.yagay.xhongguo.ui.SettingsSchema.visibleItems
        fun display(item:com.yagay.xhongguo.ui.SettingsSchema.Item,v:com.yagay.xhongguo.hooks.RuntimeSettingsValues):String {
            fun b(k:String)=v.getBoolean(k)
            fun i(k:String)=v.getInt(k)
            fun on(x:Boolean)=if(x)"开启" else "关闭"
            val key=item.key
            return when(item.kind) {
                com.yagay.xhongguo.ui.SettingsSchema.Kind.MODE -> AppPlaybackModePolicy.labels[AppPlaybackModePolicy.read(b("in_app_continuous_playback"),b("in_app_audio_bar"),b("in_app_mini_player"))]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.DOUBLE_TAP_MODE -> VideoGesturePolicy.labels[VideoGesturePolicy.read(b(SettingsKeys.DISABLE_DOUBLE_TAP),b(VideoGesturePolicy.REVEAL))]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.QUALITY_MODE -> QualityModePolicy.labels[QualityModePolicy.read(true,b(SettingsKeys.MAX_QUALITY),b(SettingsKeys.QUALITY_SMOOTH),b(SettingsKeys.QUALITY_BALANCED))]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.ACTION_VISIBILITY -> listOf("正常显示","仅隐藏数字","全部隐藏")[SettingsConsolidation.mode(b(key),b(SettingsConsolidation.pairs.getValue(key)))]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.SPEED_MODE -> if(b("default_speed"))"${v.getFloat("default_speed_value")}×" else "关闭"
                com.yagay.xhongguo.ui.SettingsSchema.Kind.DOWNLOAD_MODE -> on(b(key))+" · "+SettingsRegistry.downloadKeys.joinToString("/") { i(it).toString() }
                com.yagay.xhongguo.ui.SettingsSchema.Kind.TIMELINE_PARAMETER -> TimelinePreferences.spec(key).label(i(key))
                com.yagay.xhongguo.ui.SettingsSchema.Kind.THEME -> listOf("跟随系统","浅色","深色","纯黑")[i(key).coerceIn(0,3)]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.DENSITY -> listOf("标准","紧凑")[i(key).coerceIn(0,1)]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.COLOR -> com.yagay.xhongguo.ui.UiPalette.choice(i(key)).name
                com.yagay.xhongguo.ui.SettingsSchema.Kind.CUSTOM_COLOR -> "#%06X".format(i(key) and 0xffffff)
                com.yagay.xhongguo.ui.SettingsSchema.Kind.DELAY -> "${i(key)/1000.0} 秒"
                com.yagay.xhongguo.ui.SettingsSchema.Kind.MINI_RATIO -> listOf("自动适配","固定 9:16","裁剪填充")[i(key).coerceIn(0,2)]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.MINI_AUDIO_THEME -> listOf("自动跟随","始终浅色","始终深色")[i(key).coerceIn(0,2)]
                com.yagay.xhongguo.ui.SettingsSchema.Kind.SWITCH -> on(when(key) {
                    PlayerControlPolicy.NAVIGATION_MASTER -> v.navigationEnabled()
                    SettingsConsolidation.MALL -> SettingsConsolidation.mallDisabled(v.navigationEnabled(),::b)
                    SettingsConsolidation.timer -> b(key)||b(SettingsConsolidation.timerAlias)
                    in PlayerControlPolicy.authorGroups -> PlayerControlPolicy.authorHidden(key,::b)
                    in PlayerControlPolicy.actionAliases -> PlayerControlPolicy.actionHidden(key,::b)
                    else -> b(key)
                })
                else -> v.getInt(key).toString()
            }
        }
        val changes=items.mapNotNull { item ->
            val a=display(item,before);val z=display(item,after)
            if(a==z)null else Change(item.page,item.title,a,z)
        }
        // Do not hide a stored change just because the effective composite value
        // is identical (for example, the remembered speed while disabled).
        val changedNames=changes.map { it.name }.toSet()
        val byKey=items.associateBy { it.key }
        val raw=(current.keys+values.keys).filter(SettingsTransaction::known).distinct().mapNotNull { key->
            if(current[key]==values[key])return@mapNotNull null
            val item=byKey[SettingsConsolidation.primary(key)]
            if(item?.title in changedNames)return@mapNotNull null
            fun stored(value:Any?):String=when(value) { null->"默认";true->"开启";false->"关闭";else->value.toString() }
            Change(SettingsCatalog.page(key),(item?.title ?: key)+"（保存值）",stored(current[key]),stored(values[key]))
        }
        return changes+raw
    }
    fun diff(activity:Activity,values:Map<String,Any>):List<String> = changes(activity,values).map { "${it.name}: ${it.before} → ${it.after}" }
    fun apply(activity: Activity, values: Map<String, Any>) {
        check(ModuleSettingsStore.transaction(activity,values,SettingsTransaction.Mode.RESTORE)) { "保存设置失败" }
    }
    fun restore(activity: Activity, uri: Uri) = apply(activity, read(activity, uri))
}
