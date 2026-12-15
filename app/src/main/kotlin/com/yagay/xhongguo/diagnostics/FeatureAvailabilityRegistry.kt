package com.yagay.xhongguo

import android.app.Application
import android.content.Context
import android.content.pm.PackageInfo
import android.os.Binder
import android.os.Bundle
import com.yagay.xhongguo.hooks.TargetNames
import com.yagay.xhongguo.hooks.RuntimeCapabilities
import com.yagay.xhongguo.FeatureAvailabilityPolicy.State
import com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence

/** Version-scoped capability evidence. No user configuration is overwritten. */
internal object FeatureAvailabilityRegistry {
    val packages = listOf(TargetNames.CN_PACKAGE)
    val features: Set<String> get() = setOf("system_media_playback", "in_app_continuous_playback", "in_app_mini_player",
        "audio_external_pause", "audio_call_pause", "audio_focus_pause", "max_quality", "native_swipe_delayed_release", "default_speed",
        VideoGesturePolicy.MENU, "pull_refresh", "top_zone", "status_bar", "nav_bar_off", "control_hide",
        "player_bar", "progress_off", "restore_controls_pause", "disable_shopping_mall",
        "hide_mine_shortcuts", "hide_mine_drawer", "hide_all_ads", "notification_menu", "video_longpress_settings",
        "oled_protect", "official_playback_probe", SettingsKeys.DOWNLOAD_MAX_QUALITY, "download_limit_unlimit", "vip_unlock",
        "timeline_enabled","series_current_episode_label",VideoMenuPolicy.MASTER,DanmakuMenuPolicy.DISABLE,
        "landscape_reverse_rotation") + VideoGesturePolicy.keys + VideoFillPolicy.keys +
        AdCleanupPolicy.keys + PlayerControlPolicy.keys + VideoMenuPolicy.keys + DanmakuMenuPolicy.keys + MineMenuPolicy.drawer.keys + MineMenuPolicy.shortcuts.keys
    val URI get() = ModuleSettingsStore.URI.buildUpon().appendPath("availability").build()
    private val executor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
    @Volatile private var live: Map<String, Evidence> = emptyMap()
    @Volatile private var reportIdentity: String? = null
    private var revision=0L
    private var queuedRevision=-1L
    private var queuedIdentity:String?=null
    private var localRevision=-1L
    private var localIdentity:String?=null
    private fun storage(ctx: Context) = ctx.getSharedPreferences(if(ctx.packageName==ModuleIdentity.PACKAGE)
        "feature_availability_v1" else ModuleIdentity.PREF_FILE+"_feature_availability_v1", Context.MODE_PRIVATE)
    @Suppress("DEPRECATION")
    private fun info(ctx: Context, pkg: String): PackageInfo? =
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.getOrNull()
    internal fun fingerprint(pi: PackageInfo): String {
        val ai = pi.applicationInfo
        val paths = listOfNotNull(ai?.sourceDir) + ai?.splitSourceDirs.orEmpty()
        // PackageManager metadata is identical in both processes, unlike
        // file stat results under different SELinux domains. A new install
        // or split layout invalidates cached results; not a content hash.
        val files = paths.sorted().joinToString(",")
        return "${pi.versionName}:${pi.longVersionCode}:${pi.lastUpdateTime}:$files:${BuildConfig.BUILD_REVISION}"
    }
    private fun navigation(ctx: Context): Evidence? {
        val secure = runCatching { android.provider.Settings.Secure.getInt(ctx.contentResolver, "navigation_mode", -1) }.getOrDefault(-1)
        val overlay = runCatching {
            val id = ctx.resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
            if (id == 0) -1 else ctx.resources.getInteger(id)
        }.getOrDefault(-1)
        return if (secure in 0..1 || overlay in 0..1) Evidence(State.UNSUPPORTED, "当前为按键导航")
        else null
    }
    private fun baseline(pkg: String, pi: PackageInfo, key: String): Evidence {
        return Evidence(State.UNKNOWN, "本次运行尚无 Hook 生效证据")
    }
    fun snapshot(ctx: Context, pkg: String): Map<String, Evidence> {
        val pi = info(ctx, pkg) ?: return emptyMap()
        val id = fingerprint(pi)
        MineMenuPolicy.remember(ModuleSettingsStore.prefs(ctx).all.keys)
        val runtime = FeatureRuntimeEvidence.read(ctx,pkg,id)
        val pref = if (ctx.packageName == pkg) null else storage(ctx)
        val cached = pref?.getString("$pkg:identity", null) == id
        val current = if (ctx.packageName == pkg && reportIdentity == id) live else emptyMap()
        val base = features.associateWith { key ->
            val stored = if (cached && pref != null) runCatching {
                val state = State.valueOf(pref.getString("$pkg:$key:state", "")!!)
                Evidence(state, pref.getString("$pkg:$key:reason", "").orEmpty())
            }.getOrNull() else null
            // Version-matched disk evidence is historical, not proof that the
            // current process installed and executed the hook. Treat all
            // features (including navigation) consistently.
            val historical = stored?.let { evidence ->
                if (evidence.state == State.VERIFIED || evidence.state == State.PARTIAL)
                    Evidence(State.UNKNOWN, "历史检测：${evidence.state.title}；本次运行尚未确认")
                else evidence
            }
            if (key == "nav_bar_off") navigation(ctx) ?: current[key] ?: historical ?: baseline(pkg, pi, key)
            else current[key] ?: historical ?: baseline(pkg, pi, key)
        }.toMutableMap()
        for((key,value) in runtime) if(key in base && base[key]?.state!=State.UNSUPPORTED)base[key]=value
        for((key,value) in runtime) if(value.state==State.VERIFIED) {
            val parent=MineMenuPolicy.parent(key) ?: AdCleanupPolicy.parent(key)
            if(parent!=null && parent in base && base[parent]?.state !in setOf(State.VERIFIED,State.ERROR,State.UNSUPPORTED))
                base[parent]=Evidence(State.PARTIAL,"已有子功能执行证据；未验证所有启用项")
        }
        return base
    }
    fun forUi(ctx: Context): Map<String, Evidence> {
        val targets = if (ctx.packageName in packages) listOf(ctx.packageName) else VerifiedVersionDisplay.clients.map { it.second }
        val snapshots = targets.map { snapshot(ctx, it) }.filter { it.isNotEmpty() }
        val all = features.associateWith { key ->
            FeatureAvailabilityPolicy.aggregate(snapshots.mapNotNull { it[key] })
        }.toMutableMap()
        navigation(ctx)?.let { all["nav_bar_off"] = it }
        FeatureAvailabilityPolicy.local.forEach { all[it] = Evidence(State.LOCAL, "") }
        FeatureAvailabilityPolicy.retired.forEach { all[it] = Evidence(State.UNSUPPORTED, "已停用的历史选项") }
        all["app_playback_mode"] = FeatureAvailabilityPolicy.aggregate(listOfNotNull(
            all["in_app_continuous_playback"], all["in_app_mini_player"]))
        FeatureAvailabilityPolicy.dependencies.forEach { (key, parent) -> if(all[key]==null || all[key]?.state==State.UNKNOWN)all[parent]?.let { all[key] = FeatureAvailabilityPolicy.inherited(it) } }
        return all
    }
    @Synchronized fun publishLocal(values: Map<String, Evidence>) {
        val next=values.filterKeys { it in features }.toMap()
        if(live!=next) { live=next;revision++ }
    }
    fun updateLocal(ctx:Context,key:String,value:Evidence) {
        updateLocal(ctx,mapOf(key to value))
    }
    fun updateLocal(ctx:Context,values:Map<String,Evidence>) {
        val allowed=values.filterKeys { it in features }
        if(allowed.isEmpty())return
        synchronized(this) {
            val next=live+allowed
            if(next!=live) { live=next;revision++ }
        }
        report(ctx)
    }
    fun report(ctx: Context?,force:Boolean=false) {
        if(ctx==null || ctx.packageName !in packages || Application.getProcessName()!=ctx.packageName)return
        val pi=info(ctx,ctx.packageName) ?: return
        val identity=fingerprint(pi)
        val app=ctx.applicationContext ?: ctx
        synchronized(this) {
            reportIdentity=identity
            // Persist in the target process, without starting the module app.
            if(live.isNotEmpty() && (localIdentity!=identity || localRevision!=revision)) {
                val localValues=live
                val localTicket=revision
                localRevision=localTicket;localIdentity=identity
                executor.execute {
                    val ok=runCatching { persistLocal(app,app.packageName,identity,localValues) }.getOrDefault(false)
                    if(!ok)synchronized(this@FeatureAvailabilityRegistry) {
                        if(localRevision==localTicket && localIdentity==identity)localRevision=-1L
                    }
                }
            }
            // The standalone dashboard requests a transfer only on access.
            if(live.isEmpty() || !force)return
            val values=live
            val ticket=revision
            queuedRevision=ticket;queuedIdentity=identity
            // Submit while holding the publication lock so older snapshots cannot overtake newer ones.
            executor.execute {
                val data=Bundle().apply {
                    putString("package",app.packageName);putString("identity",identity)
                    FeatureRuntimeEvidence.transfer(app,app.packageName,identity)?.let { putBundle("execution",it) }
                    for((key,value) in values) {
                        putString("$key:state",value.state.name);putString("$key:reason",value.reason.take(240))
                    }
                }
                val ok=runCatching { app.contentResolver.call(ModuleSettingsStore.URI,"feature_availability",null,data)?.getBoolean("ok")==true }.getOrDefault(false)
                if(!ok)synchronized(this@FeatureAvailabilityRegistry) {
                    if(queuedRevision==ticket && queuedIdentity==identity)queuedRevision=-1L
                }
            }
        }
    }
    private fun persistLocal(ctx:Context,pkg:String,id:String,values:Map<String,Evidence>):Boolean {
        val edit=storage(ctx).edit().putString("$pkg:identity",id)
        for(key in features) {
            val value=values[key]
            if(value==null || value.state==State.LOCAL) {
                edit.remove("$pkg:$key:state");edit.remove("$pkg:$key:reason")
            } else edit.putString("$pkg:$key:state",value.state.name).putString("$pkg:$key:reason",value.reason.take(240))
        }
        return edit.commit()
    }
    fun transferBundle(ctx:Context):Bundle? {
        if(ctx.packageName !in packages || Application.getProcessName()!=ctx.packageName)return null
        val pi=info(ctx,ctx.packageName) ?: return null
        val id=fingerprint(pi)
        val values=live
        FeatureTrace.publishRuntimeEvidence()
        if(values.isEmpty() || reportIdentity!=id)return null
        return Bundle().apply {
            putString("package",ctx.packageName);putString("identity",id)
            FeatureRuntimeEvidence.transfer(ctx,ctx.packageName,id)?.let { putBundle("execution",it) }
            for((key,value) in values) {
                putString("$key:state",value.state.name);putString("$key:reason",value.reason.take(240))
            }
        }
    }
    fun accept(ctx: Context, data: Bundle?, callerUid:Int=Binder.getCallingUid()): Bundle {
        val pkg = data?.getString("package").orEmpty()
        val caller = ctx.packageManager.getPackagesForUid(callerUid).orEmpty()
        val pi = if (pkg in packages && pkg in caller) info(ctx, pkg) else null
        val id = data?.getString("identity")
        val valid = pi != null && id == fingerprint(pi) && data != null
        if (!valid || data == null) return Bundle().apply { putBoolean("ok", false) }
        MineMenuPolicy.remember(ModuleSettingsStore.prefs(ctx).all.keys)
        FeatureRuntimeEvidence.accept(ctx,pkg,id!!,data.getBundle("execution"))
        val edit = storage(ctx).edit().putString("$pkg:identity", id)
        for (key in features) {
            val state = runCatching { State.valueOf(data.getString("$key:state").orEmpty()) }.getOrNull()
            if (state == null || state == State.LOCAL) { edit.remove("$pkg:$key:state"); edit.remove("$pkg:$key:reason") }
            else edit.putString("$pkg:$key:state", state.name).putString("$pkg:$key:reason", data.getString("$key:reason").orEmpty().take(240))
        }
        val ok = edit.commit()
        if (ok) ctx.contentResolver.notifyChange(URI, null)
        return Bundle().apply { putBoolean("ok", ok) }
    }
    fun evidence(ctx: Context, pkg: String): List<String> =
        snapshot(ctx, pkg).map { (key, value) -> "$key=${value.state.title} · ${value.reason}" }
}
