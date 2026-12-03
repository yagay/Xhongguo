package com.yagay.xhongguo

import android.content.Context
import android.content.SharedPreferences

/** One-time, edition-specific migration of the previous preferences filename.
 * Only this boundary knows the legacy names. Never use them for live reads,
 * host XML observation, new writes or inter-process routing.
 *
 * The marker is in a separate file, so resetting/restoring feature settings
 * cannot inadvertently resurrect a previously migrated snapshot.
 */
internal object SettingsFileMigration {
    private val lock = Any()
    private val migratedContexts = HashSet<String>()
    private const val MARKER = "filename_migrated_v1"

    // Historical compatibility aliases, not distribution identity.
    private const val LEGACY_ORIGINAL = "lspilot_kejiyu"
    private const val LEGACY_LSPOSED = "lspilot_kejiyu_lsposed"

    private val oldFile get() = if (ModuleIdentity.original) LEGACY_ORIGINAL else LEGACY_LSPOSED

    fun open(ctx: Context): SharedPreferences = synchronized(lock) {
        val current = ctx.getSharedPreferences(ModuleIdentity.PREF_FILE, Context.MODE_PRIVATE)
        val key = ctx.dataDir.absolutePath + ":" + ModuleIdentity.PREF_FILE
        if (key in migratedContexts) return@synchronized current
        val marker = ctx.getSharedPreferences(ModuleIdentity.PREF_FILE + "_migration", Context.MODE_PRIVATE)
        if (marker.getBoolean(MARKER, false)) {
            migratedContexts.add(key)
            return@synchronized current
        }
        try {
            val old = ctx.getSharedPreferences(oldFile, Context.MODE_PRIVATE)
            val decision = SettingsFilenamePolicy.plan(current.all, old.all)
            // A nonempty current store always wins. Never merge stale values
            // over restored or newly edited settings, nor across editions.
            if (decision.isNotEmpty()) {
                val editor = current.edit()
                decision.forEach { (name, value) ->
                    when (value) {
                        is Boolean -> editor.putBoolean(name, value)
                        is Int -> editor.putInt(name, value)
                        is Float -> editor.putFloat(name, value)
                        is Long -> editor.putLong(name, value)
                        is String -> editor.putString(name, value)
                        is Set<*> -> editor.putStringSet(name, value.filterIsInstance<String>().toSet())
                    }
                }
                if (!editor.commit()) {
                    LogUtil.warn("设置文件迁移未持久化；保留旧文件并在下次访问重试")
                    return@synchronized current
                }
            }
            // Save the completion marker before removing the source. In
            // case cleanup fails, the marker still prevents stale reimports.
            if (!marker.edit().putBoolean(MARKER, true).commit()) {
                LogUtil.warn("设置迁移标记保存失败；保留旧文件")
                return@synchronized current
            }
            migratedContexts.add(key)
            if (old.all.isNotEmpty()) {
                if (!ctx.deleteSharedPreferences(oldFile)) LogUtil.warn("旧设置文件清理失败；不再读取")
                else LogUtil.info("设置文件迁移完成")
            }
        } catch (e: Exception) {
            LogUtil.warn("设置文件迁移暂未完成: " + e.javaClass.simpleName)
        }
        current
    }
}

/** Pure decision shared with regression tests. SharedPreferences values are
 * scalars or string sets; keep metadata and unknown legacy keys verbatim. */
internal object SettingsFilenamePolicy {
    fun plan(current: Map<String, *>, legacy: Map<String, *>): Map<String, Any> {
        if (current.isNotEmpty()) return emptyMap()
        return legacy.mapNotNull { (key, value) ->
            val valid: Any? = when (value) {
                is Boolean, is Int, is Float, is Long, is String -> value
                is Set<*> -> value.takeIf { it.all { item -> item is String } }?.toSet()
                else -> null
            }
            valid?.let { key to it }
        }.toMap()
    }
}
