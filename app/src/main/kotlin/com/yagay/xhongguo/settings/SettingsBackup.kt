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
        val names = com.yagay.xhongguo.ui.SettingsSchema.items.associate { it.key to it.title }
        val keys=(current.keys+values.keys).filter(SettingsTransaction::known).toSet()
        return keys.filter { current[it] != values[it] }.map {
            Change(SettingsCatalog.page(it),names[it] ?: it,current[it]?.toString() ?: "默认",values[it]?.toString() ?: "默认")
        }
    }
    fun diff(activity:Activity,values:Map<String,Any>):List<String> = changes(activity,values).map { "${it.name}: ${it.before} → ${it.after}" }
    fun apply(activity: Activity, values: Map<String, Any>) {
        check(ModuleSettingsStore.transaction(activity,values,SettingsTransaction.Mode.RESTORE)) { "保存设置失败" }
    }
    fun restore(activity: Activity, uri: Uri) = apply(activity, read(activity, uri))
}
