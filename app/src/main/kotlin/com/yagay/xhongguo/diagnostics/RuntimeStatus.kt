package com.yagay.xhongguo

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.SystemClock

/** Last observed events, not a claim that the remote process is currently alive. */
internal object RuntimeStatus {
    val keys = setOf("hook_init", "settings_sync", "audio_snapshot", "playback", "media_metadata", "audio_resume",
        "native_contract", "native_transport")
    private val last = HashMap<String, Long>()
    private val executor by lazy { java.util.concurrent.Executors.newSingleThreadExecutor() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences(if(ctx.packageName==ModuleIdentity.PACKAGE)
        "runtime_evidence_v1" else ModuleIdentity.PREF_FILE+"_runtime_evidence_v1", Context.MODE_PRIVATE)
    val URI get() = ModuleSettingsStore.URI.buildUpon().appendPath("runtime").build()
    @Suppress("DEPRECATION")
    private fun identity(ctx: Context, pkg: String): String? = runCatching {
        val pi = ctx.packageManager.getPackageInfo(pkg, 0)
        "${pi.longVersionCode}:${pi.lastUpdateTime}:${BuildConfig.BUILD_REVISION}"
    }.getOrNull()
    fun report(ctx: Context?, key: String) {
        if (ctx == null || key !in keys ||
            ctx.packageName !in setOf("com.phoenix.read", "com.phoenix.read.oversea.gp") ||
            Application.getProcessName() != ctx.packageName) return
        val now = SystemClock.elapsedRealtime()
        synchronized(last) {
            if (last[key]?.let { now - it in 0L..15_000L } == true) return
            last[key] = now
        }
        val app = ctx.applicationContext ?: ctx
        val wall=System.currentTimeMillis()
        executor.execute {
            val id=identity(app,app.packageName)
            if(id!=null)runCatching {
                prefs(app).edit().putLong("${app.packageName}:$key",now)
                    .putLong("${app.packageName}:$key:wall",wall)
                    .putString("${app.packageName}:$key:identity",id).commit()
            }
        }
    }
    /** Only a user-opened management screen requests a transfer to its provider. */
    fun flush(ctx:Context) {
        if(Application.getProcessName()!=ctx.packageName)return
        val app=ctx.applicationContext ?: ctx
        executor.execute {
            val pkg=app.packageName
            val id=identity(app,pkg) ?: return@execute
            val stored=prefs(app)
            for(key in keys) {
                if(stored.getString("$pkg:$key:identity",null)!=id)continue
                val elapsed=stored.getLong("$pkg:$key",-1L)
                val wall=stored.getLong("$pkg:$key:wall",0L)
                if(!validObservation(elapsed,wall))continue
                runCatching {
                    app.contentResolver.call(ModuleSettingsStore.URI,"runtime_status",null,Bundle().apply {
                        putString("key",key);putString("package",pkg);putString("identity",id)
                        putLong("observed_elapsed",elapsed);putLong("observed_wall",wall)
                    })
                }
            }
        }
    }
    private fun validObservation(at:Long,wall:Long):Boolean {
        val age=SystemClock.elapsedRealtime()-at
        return at>=0L && age>=0L && wall>0L &&
            kotlin.math.abs(System.currentTimeMillis()-wall-age)<=120_000L
    }
    fun transferBundles(ctx:Context):ArrayList<Bundle> {
        val result=ArrayList<Bundle>()
        if(Application.getProcessName()!=ctx.packageName)return result
        val pkg=ctx.packageName
        val id=identity(ctx,pkg) ?: return result
        val stored=prefs(ctx)
        for(key in keys) {
            if(stored.getString("$pkg:$key:identity",null)!=id)continue
            val elapsed=stored.getLong("$pkg:$key",-1L)
            val wall=stored.getLong("$pkg:$key:wall",0L)
            if(!validObservation(elapsed,wall))continue
            result.add(Bundle().apply {
                putString("key",key);putString("package",pkg);putString("identity",id)
                putLong("observed_elapsed",elapsed);putLong("observed_wall",wall)
            })
        }
        return result
    }
    fun accept(ctx: Context, data: Bundle?,callerUid:Int=android.os.Binder.getCallingUid()): Bundle {
        val key = data?.getString("key").orEmpty()
        val pkg = data?.getString("package").orEmpty()
        val callers = ctx.packageManager.getPackagesForUid(callerUid).orEmpty()
        val ok = key in keys && pkg in setOf("com.phoenix.read", "com.phoenix.read.oversea.gp") &&
            pkg in callers
        if (ok) {
            val id = identity(ctx, pkg) ?: return Bundle().apply { putBoolean("ok", false) }
            if (data==null || data.getString("identity") != id) return Bundle().apply { putBoolean("ok", false) }
            val at=data.getLong("observed_elapsed",SystemClock.elapsedRealtime())
            val wall=data.getLong("observed_wall",System.currentTimeMillis())
            if(!validObservation(at,wall))return Bundle().apply { putBoolean("ok",false) }
            val existing=prefs(ctx)
            if(existing.getString("$pkg:$key:identity",null)==id &&
                existing.getLong("$pkg:$key",-1L)>at)return Bundle().apply { putBoolean("ok",true) }
            existing.edit().putLong("$pkg:$key", at)
                .putLong("$pkg:$key:wall", wall)
                .putString("$pkg:$key:identity", id).apply()
            ctx.contentResolver.notifyChange(URI, null)
        }
        return Bundle().apply { putBoolean("ok", ok) }
    }
    fun describe(ctx: Context, pkg: String, key: String): String {
        val p = prefs(ctx)
        val id = identity(ctx, pkg) ?: return "尚未收到证据"
        if (p.getString("$pkg:$key:identity", null) != id) return "尚未收到当前版本证据"
        val at = p.getLong("$pkg:$key", -1L)
        val wall = p.getLong("$pkg:$key:wall", 0L)
        val age = SystemClock.elapsedRealtime() - at
        if (at < 0 || age < 0 || wall == 0L ||
            kotlin.math.abs(System.currentTimeMillis() - wall - age) > 120_000L) return "尚未收到证据"
        if (key == "audio_snapshot" && age > 30000L) return "上次收到，当前状态未知"
        return "已观察 · " + when { age < 60_000L -> "刚刚"; age < 3600000L -> "${age / 60000} 分钟前"; else -> "${age / 3600000} 小时前" }
    }
}
