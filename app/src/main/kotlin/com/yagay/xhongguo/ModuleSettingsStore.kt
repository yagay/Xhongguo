package com.yagay.xhongguo

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** One module-owned settings file, shared with the hooked target via an allowlisted provider. */
object ModuleSettingsStore {
    const val PREF_FILE = "lspilot_kejiyu"
    // Pure settings metadata is also used by JVM regression tests. Resolve
    // Android framework objects only when the provider is actually accessed.
    val URI: Uri by lazy { Uri.parse("content://com.yagay.xhongguo.settings/config") }
    private val baseBooleans = setOf(
        "master_on", "status_bar", "control_hide", "player_bar", "ad_block",
        "pull_refresh", "top_zone", "nav_bar_off", "progress_off",
        "restore_controls_pause", "vip_unlock", "vip_icon", "max_quality",
        "default_speed", "double_tap_comment", "oled_protect", "quality_smooth", "quality_balanced", "native_swipe_delayed_release",
        "notification_menu", "download_limit_unlimit", "video_longpress_settings",
        "disable_shopping_mall", "in_app_mini_player", "system_media_playback",
        "in_app_continuous_playback", "in_app_audio_bar", "continuity_protect_unknown_pause", "continuity_protect_unknown_stop", "mini_fallback_bar", "audio_focus_pause", "audio_call_pause", "audio_focus_auto_resume", "audio_call_auto_resume", "audio_focus_pause_duck", "audio_external_pause", "audio_external_auto_resume",
        "hide_mine_shortcuts", "hide_mine_drawer", "hide_all_ads", "official_playback_probe",
        "mine_hide_benefits", "mine_hide_orders", "mine_hide_messages", "mine_hide_games", "mine_hide_following", "mine_hide_creator", "mine_hide_wallet", "mine_hide_membership", "mine_hide_game_center",
        "auto_hide_unsupported", "show_unsupported", "show_experimental",
        "timeline_enabled", "timeline_home", "timeline_series", "series_current_episode_label"
    )
    val BOOLEANS: Set<String> get() = baseBooleans + MineMenuPolicy.drawer.keys + MineMenuPolicy.shortcuts.keys + VideoMenuPolicy.keys + VideoMenuPolicy.MASTER + DanmakuMenuPolicy.keys + AdCleanupPolicy.keys + PlayerControlPolicy.keys + PlayerControlPolicy.MASTER
    // Same default for module UI, target Hook and diagnostic export.
    fun defaultBoolean(key: String): Boolean = SettingsCatalog.definition(key).defaultEnabled

    internal fun writeBoolean(editor: SharedPreferences.Editor, key: String, value: Boolean) {
        editor.putBoolean(key, value)
        if (value) SettingsCatalog.otherMode(key)?.let { editor.putBoolean(it, false) }
    }

    const val EXTERNAL_RESUME_DELAY = "audio_external_resume_delay_ms"
    val EXTERNAL_RESUME_DELAYS = intArrayOf(1000, 2000, 3000, 5000, 10000)
    fun externalResumeDelay(prefs: SharedPreferences?): Int =
        (prefs?.getInt(EXTERNAL_RESUME_DELAY, 1000) ?: 1000).coerceIn(1000, 10000)

    internal fun validInt(key: String, value: Int): Boolean =
        when (key) {
            EXTERNAL_RESUME_DELAY -> value in 1000..10000
            "ui_theme" -> value in 0..3
            "mini_window_ratio", "mini_audio_bar_theme" -> value in 0..2
            in TimelinePreferences.keys -> TimelinePreferences.valid(key,value)
            "ui_density" -> value in 0..1
            "ui_color" -> value in 0..7
            "ui_custom_rgb" -> value in 0..0xFFFFFF
            else -> value in 1..999_999_999
        }

    val FLOATS = setOf("default_speed_value")
    val INTS = setOf(
        "download_limit_one_day_episode", "download_limit_one_day_series",
        "download_limit_total_series", EXTERNAL_RESUME_DELAY, "ui_theme", "ui_density", "ui_color", "ui_custom_rgb", "mini_window_ratio", "mini_audio_bar_theme"
    ) + TimelinePreferences.keys

    fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    fun notifyChanged(ctx: Context) { ctx.contentResolver.notifyChange(URI, null) }

    // Atomic settings transactions for radio modes, numeric forms and reset.
    fun saveBatch(ctx: Context, values: Map<String, Any>): Boolean {
        val prefs = prefs(ctx)
        val edit = prefs.edit()
        if (values["in_app_mini_player"] == true && values["in_app_continuous_playback"] == true) return false
        val booleanKeys=BOOLEANS
        for ((key, value) in values) {
            when {
                key in booleanKeys && value is Boolean -> edit.putBoolean(key, value)
                key in INTS && value is Int && validInt(key, value) -> edit.putInt(key, value)
                key in FLOATS && value is Float && value.isFinite() && value in 0.75f..3f -> edit.putFloat(key, value)
                else -> return false
            }
        }
        if (values["in_app_mini_player"] == true) edit.putBoolean("in_app_continuous_playback", false)
        if (values["in_app_continuous_playback"] == true) edit.putBoolean("in_app_mini_player", false)
        val ok = edit.commit()
        if (ok) notifyChanged(ctx)
        return ok
    }

    fun pushBatch(ctx: Context, values: Map<String, Any>): Boolean {
        val data = Bundle()
        for ((key, value) in values) when (value) {
            is Boolean -> data.putBoolean(key, value)
            is Int -> data.putInt(key, value)
            is Float -> data.putFloat(key, value)
            else -> return false
        }
        return runCatching { ctx.contentResolver.call(URI, "set_batch", null, data)?.getBoolean("ok") == true }.getOrDefault(false)
    }

    fun save(ctx: Context, key: String, value: Any): Boolean {
        val editor = prefs(ctx).edit()
        when {
            key in BOOLEANS && value is Boolean -> writeBoolean(editor, key, value)
            key in FLOATS && value is Float && value.isFinite() -> editor.putFloat(key, value)
            key in INTS && value is Int && validInt(key, value) -> editor.putInt(key, value)
            else -> return false
        }
        val ok = editor.commit()
        if (ok) notifyChanged(ctx)
        return ok
    }

    fun pushFromTarget(ctx: Context, key: String, value: Any): Boolean {
        val data = Bundle().apply {
            putString("key", key)
            when (value) {
                is Boolean -> putBoolean("b", value)
                is Float -> putFloat("f", value)
                is Int -> putInt("i", value)
                else -> return false
            }
        }
        return try {
            ctx.contentResolver.call(URI, "set", null, data)?.getBoolean("ok") == true
        } catch (_: Throwable) { false }
    }

    fun importIfEmpty(ctx: Context, old: Map<String, *>): Boolean {
        val data = Bundle()
        BOOLEANS.forEach { (old[it] as? Boolean)?.let { v -> data.putBoolean(it, v) } }
        FLOATS.forEach { (old[it] as? Float)?.let { v -> data.putFloat(it, v) } }
        INTS.forEach { (old[it] as? Int)?.let { v -> data.putInt(it, v) } }
        if (data.isEmpty) return false
        return try {
            ctx.contentResolver.call(URI, "import", null, data)?.getBoolean("ok") == true
        } catch (_: Throwable) { false }
    }

    /** Mirror to target-local prefs so legacy XML readers observe the same settings. */
    fun pullIntoTarget(ctx: Context, local: SharedPreferences): Boolean {
        val data = try {
            ctx.contentResolver.call(URI, "snapshot", null, null)
        } catch (_: Throwable) { null } ?: return false
        if (!data.getBoolean("_configured", false)) return false
        MineMenuPolicy.remember(data.keySet())
        val values = local.all
        val edit = local.edit()
        var dirty = false
        BOOLEANS.forEach { key ->
            if (data.containsKey(key)) {
                val v = data.getBoolean(key)
                if (values[key] != v) { edit.putBoolean(key, v); dirty = true }
            } else if (values.containsKey(key)) { edit.remove(key); dirty = true }
        }
        FLOATS.forEach { key ->
            if (data.containsKey(key)) {
                val v = data.getFloat(key)
                if (values[key] != v) { edit.putFloat(key, v); dirty = true }
            } else if (values.containsKey(key)) { edit.remove(key); dirty = true }
        }
        INTS.forEach { key ->
            if (data.containsKey(key)) {
                val v = data.getInt(key)
                if (values[key] != v) { edit.putInt(key, v); dirty = true }
            } else if (values.containsKey(key)) { edit.remove(key); dirty = true }
        }
        return !dirty || edit.commit()
    }
}

class ModuleSettingsProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    private fun enforceTrustedCaller(ctx: Context) {
        if (Binder.getCallingUid() == ctx.applicationInfo.uid) return
        val pkgs = ctx.packageManager.getPackagesForUid(Binder.getCallingUid()).orEmpty()
        if (pkgs.none { it == "com.phoenix.read" || it == "com.phoenix.read.oversea.gp" }) {
            throw SecurityException("Xhongguo settings provider: caller not allowed")
        }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return Bundle()
        enforceTrustedCaller(ctx)
        val prefs = ModuleSettingsStore.prefs(ctx)
        MineMenuPolicy.remember(prefs.all.keys)
        return when (method) {
            "mine_shortcut_discovery" -> {
                val labels = extras?.getStringArrayList("labels").orEmpty().take(100)
                val keys = labels.map(MineMenuPolicy::shortcutKey).filter(MineMenuPolicy::isShortcutKey)
                    .distinct().filterNot(prefs::contains)
                    .take((100 - prefs.all.keys.count(MineMenuPolicy::isShortcutKey)).coerceAtLeast(0))
                val editor = prefs.edit()
                keys.forEach { editor.putBoolean(it, false) }
                val ok = keys.isEmpty() || editor.commit()
                if (ok && keys.isNotEmpty()) {
                    MineMenuPolicy.remember(prefs.all.keys)
                    ModuleSettingsStore.notifyChanged(ctx)
                }
                Bundle().apply { putBoolean("ok", ok) }
            }
            "mine_drawer_discovery" -> {
                val labels = extras?.getStringArrayList("labels").orEmpty().take(200)
                val keys = labels.map(MineMenuPolicy::dynamicKey).filter(MineMenuPolicy::isDynamicKey)
                    .filter { it.removePrefix("mine_drawer_item:") !in MineMenuPolicy.legacyDrawer.values }
                    .distinct().filterNot(prefs::contains)
                    .take((500 - prefs.all.keys.count(MineMenuPolicy::isDynamicKey)).coerceAtLeast(0))
                val editor = prefs.edit()
                keys.forEach { editor.putBoolean(it, false) }
                val ok = keys.isEmpty() || editor.commit()
                if (ok && keys.isNotEmpty()) {
                    MineMenuPolicy.remember(prefs.all.keys)
                    ModuleSettingsStore.notifyChanged(ctx)
                }
                Bundle().apply { putBoolean("ok", ok) }
            }
            "snapshot" -> Bundle().apply {
                putBoolean("_configured", prefs.all.isNotEmpty())
                ModuleSettingsStore.BOOLEANS.forEach {
                    if (prefs.contains(it)) putBoolean(it, prefs.getBoolean(it, false))
                }
                ModuleSettingsStore.FLOATS.forEach {
                    if (prefs.contains(it)) putFloat(it, prefs.getFloat(it, 1f))
                }
                ModuleSettingsStore.INTS.forEach {
                    if (prefs.contains(it)) putInt(it, prefs.getInt(it, 99999))
                }
            }
            "set_batch" -> {
                val values = extras?.let { bundle -> bundle.keySet().associateWith { bundle.get(it) } }.orEmpty()
                val valid = values.values.all { it is Boolean || it is Int || it is Float }
                @Suppress("UNCHECKED_CAST")
                val ok = valid && values.isNotEmpty() && ModuleSettingsStore.saveBatch(ctx, values as Map<String, Any>)
                Bundle().apply { putBoolean("ok", ok) }
            }
            "runtime_status" -> RuntimeStatus.accept(ctx, extras)
            "feature_availability" -> FeatureAvailabilityRegistry.accept(ctx, extras)
            "set" -> {
                val key = extras?.getString("key").orEmpty()
                val editor = prefs.edit()
                val valid = when {
                    key in ModuleSettingsStore.BOOLEANS && extras?.containsKey("b") == true -> {
                        ModuleSettingsStore.writeBoolean(editor, key, extras.getBoolean("b")); true
                    }
                    key in ModuleSettingsStore.FLOATS && extras?.containsKey("f") == true -> {
                        val v = extras.getFloat("f")
                        if (v.isFinite()) { editor.putFloat(key, v); true } else false
                    }
                    key in ModuleSettingsStore.INTS && extras?.containsKey("i") == true -> {
                        val v = extras.getInt("i")
                        if (ModuleSettingsStore.validInt(key, v)) { editor.putInt(key, v); true } else false
                    }
                    else -> false
                }
                val ok = valid && editor.commit()
                if (ok) ModuleSettingsStore.notifyChanged(ctx)
                Bundle().apply { putBoolean("ok", ok) }
            }
            "import" -> {
                // A target-local legacy mirror is only a one-time migration.
                // Do not resurrect values removed by a newer configuration.
                if (prefs.all.isNotEmpty()) return Bundle().apply { putBoolean("ok", false) }
                val editor = prefs.edit()
                var count = 0
                if (extras != null) {
                    ModuleSettingsStore.BOOLEANS.forEach { key ->
                        if (extras.containsKey(key) && !prefs.contains(key)) { editor.putBoolean(key, extras.getBoolean(key)); count++ }
                    }
                    ModuleSettingsStore.FLOATS.forEach { key ->
                        if (extras.containsKey(key) && !prefs.contains(key) && extras.getFloat(key).isFinite()) {
                            editor.putFloat(key, extras.getFloat(key)); count++
                        }
                    }
                    ModuleSettingsStore.INTS.forEach { key ->
                        val v = extras.getInt(key, -1)
                        if (extras.containsKey(key) && !prefs.contains(key) && ModuleSettingsStore.validInt(key, v)) {
                            editor.putInt(key, v); count++
                        }
                    }
                }
                val ok = count > 0 && editor.commit()
                if (ok) ModuleSettingsStore.notifyChanged(ctx)
                Bundle().apply { putBoolean("ok", ok) }
            }
            else -> super.call(method, arg, extras)
        }
    }
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<out String>?): Int = 0
}
