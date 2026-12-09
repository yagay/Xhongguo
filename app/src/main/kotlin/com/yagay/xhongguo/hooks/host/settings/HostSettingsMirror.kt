package com.yagay.xhongguo.hooks

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.RemoteConfigPolicy
import com.yagay.xhongguo.SettingsWriteDispatcher

/** Single runtime source: framework snapshot first, durable target cache second.
 * Provider IPC is reserved for migration, explicit writes and compatibility. */
internal class HostSettingsMirror(private val main:Handler,private val reconcile:(Context)->Unit) {
    @Volatile var preferences:SharedPreferences?=null
        private set
    private var context:Context?=null
    @Volatile private var remote:SharedPreferences?=null
    private var observer:ContentObserver?=null
    private var evidenceObserver:ContentObserver?=null
    private var observerDenied=false
    private var evidenceObserverDenied=false
    private var ready=false
    private var pending=false
    private var providerPending=false
    private var running=false
    private var fallbackResolved=false
    private var lastFallbackAt=-30_000L
    private val syncTask=Runnable { synchronize() }
    private val remoteListener=SharedPreferences.OnSharedPreferenceChangeListener { _,_->main.post { schedule(false) } }
    fun bindFramework(prefs:SharedPreferences?) {
        if(remote===prefs)return
        runCatching { remote?.unregisterOnSharedPreferenceChangeListener(remoteListener) }
        remote=prefs
        runCatching { prefs?.registerOnSharedPreferenceChangeListener(remoteListener) }
            .onFailure { LogUtil.warn("框架配置监听不可用: "+it.javaClass.simpleName) }
    }
    fun frameworkSnapshot()=runCatching { remote?.all?.let(RemoteConfigPolicy::decode) }.getOrNull()
    /** Cross-process download requests prefer a current framework snapshot;
     * otherwise the existing disk reader can see another process's cache. */
    fun latestValues(disk:Map<String,*>):Map<String,*> {
        val snapshot=frameworkSnapshot()
        val revision=maxOf(preferences?.all?.get(RemoteConfigPolicy.REVISION) as? Long ?: 0L,
            disk[RemoteConfigPolicy.REVISION] as? Long ?: 0L)
        return if(snapshot!=null && RemoteConfigPolicy.usable(snapshot,revision))snapshot.values else disk
    }
    private fun applyFramework(prefs:SharedPreferences):Boolean {
        val snapshot=frameworkSnapshot() ?: return false
        val localRevision=prefs.all[RemoteConfigPolicy.REVISION] as? Long ?: 0L
        if(!RemoteConfigPolicy.usable(snapshot,localRevision))return false
        if(snapshot.revision==localRevision && com.yagay.xhongguo.SettingsTransaction.snapshot(prefs.all)==snapshot.values)return true
        return ModuleSettingsStore.applyRemote(prefs,snapshot)
    }
    fun attach(ctx:Context,mirror:Boolean):SharedPreferences {
        val app=ctx.applicationContext ?: ctx
        context=app
        val prefs=preferences ?: ModuleSettingsStore.prefs(app).also { preferences=it }
        if(app.packageName==TargetNames.CN_PACKAGE || app.packageName==TargetNames.OVERSEA_PACKAGE) {
            register(app)
            com.yagay.xhongguo.DiagnosticEvidenceBridge.bindHost(app)
            if(mirror && !running) {
                val wasReady=ready
                ready=applyFramework(prefs)
                if(ready && !wasReady) {
                    LogUtil.info("运行配置: LSPosed Remote Preferences")
                    com.yagay.xhongguo.RuntimeStatus.report(app,"settings_sync")
                }
                val now=android.os.SystemClock.uptimeMillis()
                if(!ready && !fallbackResolved && now-lastFallbackAt>=30_000L) {
                    lastFallbackAt=now
                    // Keep cached configuration usable immediately; only first
                    // migration/unsupported framework requests the provider.
                    LogUtil.info("运行配置: 本地缓存；按需迁移或兼容同步")
                    schedule(true)
                }
            }
        }
        return prefs
    }
    private fun register(ctx:Context) {
        if(observer==null && !observerDenied) {
            val candidate=object:ContentObserver(main) {
                override fun onChange(selfChange:Boolean) { schedule(true) }
            }
            runCatching {
                ctx.contentResolver.registerContentObserver(ModuleSettingsStore.URI,false,candidate)
                observer=candidate
            }.onFailure {
                if(it is SecurityException)observerDenied=true
                LogUtil.warn("兼容设置监听不可用: "+it.javaClass.name+"；继续使用框架配置")
            }
        }
        if(evidenceObserver==null && !evidenceObserverDenied && android.app.Application.getProcessName()==ctx.packageName) {
            val candidate=object:ContentObserver(main) {
                override fun onChange(selfChange:Boolean) {
                    if(android.app.Application.getProcessName()!=ctx.packageName)return
                    com.yagay.xhongguo.RuntimeStatus.flush(ctx)
                    com.yagay.xhongguo.FeatureAvailabilityRegistry.report(ctx,force=true)
                    NativeMineMenu.flushDiscovered()
                }
            }
            runCatching {
                ctx.contentResolver.registerContentObserver(ModuleSettingsStore.DIAGNOSTIC_REQUEST_URI,false,candidate)
                evidenceObserver=candidate
            }.onFailure {
                if(it is SecurityException)evidenceObserverDenied=true
                LogUtil.warn("诊断请求监听不可用: "+it.javaClass.name+"；本地快照仍保留")
            }
        }
    }
    private fun schedule(allowProvider:Boolean) {
        pending=true
        providerPending=providerPending || allowProvider
        main.removeCallbacks(syncTask)
        main.postDelayed(syncTask,60L)
    }
    private fun synchronize() {
        if(running || !pending)return
        val ctx=context ?: return
        val prefs=preferences ?: return
        val explicitProvider=providerPending
        pending=false;providerPending=false;running=true
        SettingsWriteDispatcher.submit({
            val frameworkOk=applyFramework(prefs)
            // A provider notification is emitted only by a permanent write or
            // migration; it may carry a newer revision when service is offline.
            if(explicitProvider) {
                if(!frameworkOk && prefs.all[RemoteConfigPolicy.REVISION]==null)
                    ModuleSettingsStore.importIfEmpty(ctx,prefs.all)
                // Permanent-write notifications cover a possible failed
                // framework publication. Normal remote change callbacks do
                // not use this route.
                val providerOk=ModuleSettingsStore.pullIntoTarget(ctx,prefs)
                frameworkOk || providerOk
            } else frameworkOk
        }) { ok->
            running=false
            ready=ok
            if(explicitProvider && ok)fallbackResolved=true
            if(ok) {
                com.yagay.xhongguo.RuntimeStatus.report(ctx,"settings_sync")
                LogUtil.info("运行配置: 已同步 revision="+(prefs.all[RemoteConfigPolicy.REVISION] ?: 0))
                runCatching { reconcile(ctx) }.onFailure { LogUtil.warn("运行配置应用失败: "+it.javaClass.simpleName) }
            } else LogUtil.warn("运行配置: 保留最后有效本地缓存")
            if(pending) { main.removeCallbacks(syncTask);main.post(syncTask) }
        }
    }
}
