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
    val BOOLEANS:Set<String> get()=SettingsRegistry.booleanKeys
    // Same default for module UI, target Hook and diagnostic export.
    fun defaultBoolean(key: String): Boolean = SettingsRegistry.defaultBoolean(key)

    internal fun writeBoolean(editor: SharedPreferences.Editor, key: String, value: Boolean) {
        editor.putBoolean(key, value)
        if (value) SettingsCatalog.otherMode(key)?.let { editor.putBoolean(it, false) }
    }

    const val EXTERNAL_RESUME_DELAY=SettingsRegistry.EXTERNAL_RESUME_DELAY
    val EXTERNAL_RESUME_DELAYS=SettingsRegistry.resumeDelays.toIntArray()
    fun externalResumeDelay(prefs:SharedPreferences?):Int=
        (prefs?.getInt(EXTERNAL_RESUME_DELAY,SettingsRegistry.defaultInt(EXTERNAL_RESUME_DELAY))
            ?: SettingsRegistry.defaultInt(EXTERNAL_RESUME_DELAY)).coerceIn(1000,10000)
    internal fun validInt(key:String,value:Int)=SettingsRegistry.validInt(key,value)
    val FLOATS=SettingsRegistry.floatKeys
    val INTS=SettingsRegistry.intKeys

    fun prefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    fun notifyChanged(ctx: Context) { ctx.contentResolver.notifyChange(URI, null) }

    // Atomic settings transactions for radio modes, numeric forms and reset.
    private fun writeValue(editor:SharedPreferences.Editor,key:String,value:Any,booleanKeys:Set<String>,strictSpeed:Boolean):Boolean {
        when {
            key in booleanKeys && value is Boolean -> writeBoolean(editor,key,value)
            key in INTS && value is Int && validInt(key,value)->editor.putInt(key,value)
            key in FLOATS && value is Float && SettingsRegistry.validSpeed(value,strictSpeed)->editor.putFloat(key,value)
            else->return false
        }
        return true
    }
    fun saveBatch(ctx: Context, values: Map<String, Any>): Boolean {
        val prefs = prefs(ctx)
        val edit = prefs.edit()
        if (values["in_app_mini_player"] == true && values["in_app_continuous_playback"] == true) return false
        val booleanKeys=BOOLEANS
        for((key,value) in values)if(!writeValue(edit,key,value,booleanKeys,true))return false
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
        if(!writeValue(editor,key,value,BOOLEANS,false))return false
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
                val key=extras?.getString("key").orEmpty()
                val value=when {
                    key in ModuleSettingsStore.BOOLEANS && extras?.containsKey("b")==true->extras.getBoolean("b")
                    key in ModuleSettingsStore.FLOATS && extras?.containsKey("f")==true->extras.getFloat("f")
                    key in ModuleSettingsStore.INTS && extras?.containsKey("i")==true->extras.getInt("i")
                    else->null
                }
                val ok=value!=null && ModuleSettingsStore.save(ctx,key,value)
                Bundle().apply { putBoolean("ok",ok) }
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
