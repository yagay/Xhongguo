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
    const val PREF_FILE = ModuleIdentity.PREF_FILE
    // Pure settings metadata is also used by JVM regression tests. Resolve
    // Android framework objects only when the provider is actually accessed.
    val URI: Uri by lazy { Uri.parse("content://${ModuleIdentity.SETTINGS_AUTHORITY}/config") }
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

    internal val transactionLock=Any()
    private fun writeValue(editor:SharedPreferences.Editor,key:String,value:Any) {
        when(value) {
            is Boolean->editor.putBoolean(key,value)
            is Int->editor.putInt(key,value)
            is Float->editor.putFloat(key,value)
            else->error("unsupported settings value")
        }
    }
    private fun commit(prefs:SharedPreferences,plan:SettingsTransaction.Plan,restored:Boolean=false):Boolean {
        if(plan.writes.isEmpty() && plan.removals.isEmpty() && !restored)return true
        val edit=prefs.edit()
        plan.removals.forEach(edit::remove)
        plan.writes.forEach { (key,value)->writeValue(edit,key,value) }
        if(restored)edit.putBoolean("_backup_restored",true)
        return edit.commit()
    }
    internal fun transaction(ctx:Context,values:Map<String,*>,mode:SettingsTransaction.Mode,
                             strictSpeed:Boolean=true):Boolean=synchronized(transactionLock) {
        val prefs=prefs(ctx)
        val current=prefs.all
        if(mode==SettingsTransaction.Mode.LEGACY && current.isNotEmpty())return@synchronized false
        val plan=SettingsTransaction.plan(current,values,mode,strictSpeed) ?: return@synchronized false
        if(mode==SettingsTransaction.Mode.LEGACY && plan.writes.isEmpty())return@synchronized false
        val ok=commit(prefs,plan,mode==SettingsTransaction.Mode.RESTORE)
        if(ok) {
            MineMenuPolicy.remember(prefs.all.keys)
            notifyChanged(ctx)
        }
        ok
    }
    fun saveBatch(ctx:Context,values:Map<String,Any>):Boolean=
        transaction(ctx,values,SettingsTransaction.Mode.UPDATE)

    internal fun bundleValues(bundle:Bundle):Map<String,Any?> =
        bundle.keySet().associateWith { bundle.get(it) }
    internal fun bundle(values:Map<String,Any>):Bundle=Bundle().apply {
        for((key,value) in values)when(value) {
            is Boolean->putBoolean(key,value)
            is Int->putInt(key,value)
            is Float->putFloat(key,value)
        }
    }
    fun pushBatch(ctx: Context, values: Map<String, Any>): Boolean {
        val plan=SettingsTransaction.plan(emptyMap<String,Any>(),values,SettingsTransaction.Mode.UPDATE,freezeNavigation=false) ?: return false
        val data=bundle(plan.writes)
        return runCatching { ctx.contentResolver.call(URI, "set_batch", null, data)?.getBoolean("ok") == true }.getOrDefault(false)
    }

    fun save(ctx:Context,key:String,value:Any):Boolean=
        transaction(ctx,mapOf(key to value),SettingsTransaction.Mode.UPDATE,strictSpeed=false)

    fun pushFromTarget(ctx: Context, key: String, value: Any): Boolean {
        if(!SettingsRegistry.validValue(key,value,false,true))return false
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
        val data=bundle(SettingsTransaction.snapshot(old))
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
        val plan=SettingsTransaction.mirror(local.all,bundleValues(data)) ?: return false
        val ok=commit(local,plan)
        if(ok)MineMenuPolicy.remember(data.keySet())
        return ok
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
        if(method=="runtime_status")return RuntimeStatus.accept(ctx,extras)
        if(method=="feature_availability")return FeatureAvailabilityRegistry.accept(ctx,extras)
        return synchronized(ModuleSettingsStore.transactionLock) {
        val prefs = ModuleSettingsStore.prefs(ctx)
        MineMenuPolicy.remember(prefs.all.keys)
        when (method) {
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
            "snapshot" -> {
                val current=prefs.all
                ModuleSettingsStore.bundle(SettingsTransaction.snapshot(current)).apply {
                    putBoolean("_configured",current.isNotEmpty())
                }
            }
            "set_batch" -> {
                val values=extras?.let(ModuleSettingsStore::bundleValues).orEmpty()
                val ok=values.isNotEmpty() && ModuleSettingsStore.transaction(ctx,values,SettingsTransaction.Mode.UPDATE)
                Bundle().apply { putBoolean("ok",ok) }
            }
            "set" -> {
                val key=extras?.getString("key").orEmpty()
                val field=when(SettingsRegistry.typeOf(key,true)) {
                    SettingsRegistry.ValueType.BOOLEAN->"b"
                    SettingsRegistry.ValueType.INTEGER->"i"
                    SettingsRegistry.ValueType.FLOAT->"f"
                    null->null
                }
                val value=field?.let { extras?.get(it) }
                val ok=value!=null && ModuleSettingsStore.save(ctx,key,value)
                Bundle().apply { putBoolean("ok",ok) }
            }
            "import" -> {
                val values=extras?.let(ModuleSettingsStore::bundleValues).orEmpty()
                val ok=ModuleSettingsStore.transaction(ctx,values,SettingsTransaction.Mode.LEGACY,strictSpeed=false)
                Bundle().apply { putBoolean("ok",ok) }
            }
            else -> super.call(method, arg, extras)
        }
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
