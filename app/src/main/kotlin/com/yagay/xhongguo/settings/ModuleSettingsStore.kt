package com.yagay.xhongguo

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/** Durable module settings plus a versioned framework replica. The allowlisted
 * provider remains the permanent-write and migration bridge. */
object ModuleSettingsStore {
    const val PREF_FILE = ModuleIdentity.PREF_FILE
    // Pure settings metadata is also used by JVM regression tests. Resolve
    // Android framework objects only when the provider is actually accessed.
    val URI: Uri by lazy { Uri.parse("content://${ModuleIdentity.SETTINGS_AUTHORITY}/config") }
    val DIAGNOSTIC_REQUEST_URI:Uri get()=URI.buildUpon().appendPath("request_evidence").build()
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
        SettingsFileMigration.open(ctx)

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
    private fun commit(prefs:SharedPreferences,plan:SettingsTransaction.Plan,restored:Boolean=false,revision:Long?=null):Boolean {
        if(plan.writes.isEmpty() && plan.removals.isEmpty() && !restored && revision==null)return true
        val edit=prefs.edit()
        plan.removals.forEach(edit::remove)
        plan.writes.forEach { (key,value)->writeValue(edit,key,value) }
        if(restored)edit.putBoolean("_backup_restored",true)
        if(revision!=null)edit.putLong(RemoteConfigPolicy.REVISION,revision)
        return edit.commit()
    }
    internal fun transaction(ctx:Context,values:Map<String,*>,mode:SettingsTransaction.Mode,
                             strictSpeed:Boolean=true):Boolean=synchronized(transactionLock) {
        ModuleRemoteConfig.prepareLocked(ctx)
        val prefs=prefs(ctx)
        val current=prefs.all
        if(mode==SettingsTransaction.Mode.LEGACY && current.isNotEmpty())return@synchronized false
        val plan=SettingsTransaction.plan(current,values,mode,strictSpeed) ?: return@synchronized false
        if(mode==SettingsTransaction.Mode.LEGACY && plan.writes.isEmpty())return@synchronized false
        val rev=RemoteConfigPolicy.nextRevision(current[RemoteConfigPolicy.REVISION] as? Long ?: 0L,ModuleRemoteConfig.publishedRevision())
        val ok=commit(prefs,plan,mode==SettingsTransaction.Mode.RESTORE,rev)
        if(ok) {
            MineMenuPolicy.remember(prefs.all.keys);HomeCategoryPolicy.remember(prefs.all.keys);OfficialSettingsCleanupPolicy.remember(prefs.all.keys);VideoMenuPolicy.remember(prefs.all.keys)
            // A valid local commit must remain usable even when framework IPC
            // is unavailable; live targets receive the compatibility notice.
            ModuleRemoteConfig.publishLocked(ctx,prefs)
            runCatching { notifyChanged(ctx) }.onFailure { LogUtil.warn("设置变更通知暂不可用") }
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
    /** Permanent writes only. Acknowledge the module commit and mirror the
     * authoritative revision before applying effects in the target. */
    fun saveFromTarget(ctx:Context,local:SharedPreferences,values:Map<String,Any>):Boolean =
        pushBatch(ctx,values) && pullIntoTarget(ctx,local)

    fun pushBatch(ctx: Context, values: Map<String, Any>): Boolean {
        val plan=SettingsTransaction.plan(emptyMap<String,Any>(),values,SettingsTransaction.Mode.UPDATE,freezeNavigation=false,freezeGestures=false) ?: return false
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

    /** Apply only a validated whole snapshot. An older framework replica cannot
     * overwrite a newer target cache after an offline module-side write. */
    internal fun applyRemote(local:SharedPreferences,snapshot:RemoteConfigPolicy.Snapshot):Boolean=synchronized(transactionLock) {
        val current=local.all
        val existing=current[RemoteConfigPolicy.REVISION] as? Long ?: 0L
        if(!RemoteConfigPolicy.usable(snapshot,existing))return@synchronized false
        val plan=SettingsTransaction.mirror(current,snapshot.values) ?: return@synchronized false
        val ok=commit(local,plan,revision=if(existing==snapshot.revision)null else snapshot.revision)
        if(ok) { MineMenuPolicy.remember(local.all.keys);HomeCategoryPolicy.remember(local.all.keys);OfficialSettingsCleanupPolicy.remember(local.all.keys);VideoMenuPolicy.remember(local.all.keys) }
        ok
    }
    /** Module-side migration: preserve a valid remote snapshot if local storage is pristine. */
    internal fun adoptRemoteIfEmpty(local:SharedPreferences,snapshot:RemoteConfigPolicy.Snapshot):Boolean {
        if(local.all.isNotEmpty())return false
        return applyRemote(local,snapshot)
    }
    /** Mirror to target-local prefs so legacy XML readers observe the same settings. */
    fun pullIntoTarget(ctx: Context, local: SharedPreferences): Boolean {
        val data = try {
            ctx.contentResolver.call(URI, "snapshot", null, null)
        } catch (_: Throwable) { null } ?: return false
        if (!data.getBoolean("_configured", false)) return false
        val values=bundleValues(data)
        val revision=data.getLong(RemoteConfigPolicy.REVISION,0L)
        return synchronized(transactionLock) {
            if(revision>0L) {
                val snapshot=RemoteConfigPolicy.decode(values+mapOf(RemoteConfigPolicy.SCHEMA to RemoteConfigPolicy.VERSION))
                    ?: return@synchronized false
                applyRemote(local,snapshot)
            } else {
                if((local.all[RemoteConfigPolicy.REVISION] as? Long ?: 0L)>0L)return@synchronized false
                val plan=SettingsTransaction.mirror(local.all,values) ?: return@synchronized false
                val ok=commit(local,plan)
                if(ok) { MineMenuPolicy.remember(local.all.keys);HomeCategoryPolicy.remember(local.all.keys);OfficialSettingsCleanupPolicy.remember(local.all.keys);VideoMenuPolicy.remember(local.all.keys) }
                ok
            }
        }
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
        MineMenuPolicy.remember(prefs.all.keys);HomeCategoryPolicy.remember(prefs.all.keys);OfficialSettingsCleanupPolicy.remember(prefs.all.keys);VideoMenuPolicy.remember(prefs.all.keys)
        when (method) {
            "official_settings_discovery" -> {
                val proposed=extras?.getStringArrayList("keys").orEmpty().take(OfficialSettingsCleanupPolicy.LIMIT)
                val keys=OfficialSettingsCleanupPolicy.newKeys(proposed,prefs.all.keys)
                val ok=keys.isEmpty() || ModuleSettingsStore.transaction(ctx,keys.associateWith { false },SettingsTransaction.Mode.UPDATE)
                Bundle().apply { putBoolean("ok",ok) }
            }
            "video_menu_discovery" -> {
                val proposed=extras?.getStringArrayList("keys").orEmpty().take(VideoMenuPolicy.LIMIT)
                val keys=VideoMenuPolicy.newKeys(proposed,prefs.all.keys)
                val ok=keys.isEmpty() || ModuleSettingsStore.transaction(ctx,keys.associateWith { false },SettingsTransaction.Mode.UPDATE)
                Bundle().apply { putBoolean("ok",ok) }
            }
            "home_category_discovery" -> {
                val proposed=extras?.getStringArrayList("keys").orEmpty().take(HomeCategoryPolicy.LIMIT)
                val keys=HomeCategoryPolicy.newKeys(proposed,prefs.all.keys)
                val ok=keys.isEmpty() || ModuleSettingsStore.transaction(ctx,keys.associateWith { false },SettingsTransaction.Mode.UPDATE)
                Bundle().apply { putBoolean("ok",ok) }
            }
            "mine_shortcut_discovery" -> {
                val labels = extras?.getStringArrayList("labels").orEmpty().take(100)
                val keys = labels.map(MineMenuPolicy::shortcutKey).filter(MineMenuPolicy::isShortcutKey)
                    .distinctBy { MineMenuPolicy.token(it) ?: it }.filterNot { key->prefs.contains(key) ||
                        MineMenuPolicy.token(key)?.let { token->prefs.all.keys.any { MineMenuPolicy.token(it)==token } }==true }
                    .take((100 - prefs.all.keys.count(MineMenuPolicy::isShortcutKey)).coerceAtLeast(0))
                val ok=keys.isEmpty() || ModuleSettingsStore.transaction(ctx,keys.associateWith { false },SettingsTransaction.Mode.UPDATE)
                Bundle().apply { putBoolean("ok", ok) }
            }
            "mine_drawer_discovery" -> {
                val labels = extras?.getStringArrayList("labels").orEmpty().take(200)
                val keys = labels.map(MineMenuPolicy::dynamicKey).filter(MineMenuPolicy::isDynamicKey)
                    .filter { it.removePrefix("mine_drawer_item:") !in MineMenuPolicy.legacyDrawer.values }
                    .distinctBy { MineMenuPolicy.token(it) ?: it }.filterNot { key->prefs.contains(key) ||
                        MineMenuPolicy.token(key)?.let { token->prefs.all.keys.any { MineMenuPolicy.token(it)==token } }==true }
                    .take((500 - prefs.all.keys.count(MineMenuPolicy::isDynamicKey)).coerceAtLeast(0))
                val ok=keys.isEmpty() || ModuleSettingsStore.transaction(ctx,MineMenuPolicy.discoveryDrawerValues(keys,prefs.all),SettingsTransaction.Mode.UPDATE)
                Bundle().apply { putBoolean("ok", ok) }
            }
            "snapshot" -> {
                val current=prefs.all
                ModuleSettingsStore.bundle(SettingsTransaction.snapshot(current)).apply {
                    putBoolean("_configured",current.isNotEmpty())
                    putLong(RemoteConfigPolicy.REVISION,current[RemoteConfigPolicy.REVISION] as? Long ?: 0L)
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
