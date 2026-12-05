package com.yagay.xhongguo

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

/** Module-side writer. Existing private settings stay durable and authoritative;
 * the framework holds a versioned replica for read-only injected processes.
 * A disconnected service never discards a committed local setting. */
internal object ModuleRemoteConfig {
    private val worker=java.util.concurrent.Executors.newSingleThreadExecutor { task->
        Thread(task,"xh-framework-config").apply { isDaemon=true }
    }
    private val services=linkedSetOf<XposedService>()
    @Volatile private var remote:SharedPreferences?=null
    @Volatile private var lastRevision=0L
    private var started=false
    private fun unlocked(ctx:Context)=ctx.getSystemService(UserManager::class.java)?.isUserUnlocked==true
    fun publishedRevision()=lastRevision
    // Reconnect after a Direct Boot callback or a temporary service failure.
    // Called only from an explicit module-side settings transaction.
    fun prepareLocked(ctx:Context) {
        if(ctx.packageName==ModuleIdentity.PACKAGE && remote==null && services.isNotEmpty())connectLocked(ctx)
    }
    @Synchronized fun start(ctx:Context) {
        if(started || ctx.packageName!=ModuleIdentity.PACKAGE)return
        started=true
        val app=ctx.applicationContext ?: ctx
        runCatching {
            XposedServiceHelper.registerListener(object:XposedServiceHelper.OnServiceListener {
                override fun onServiceBind(service:XposedService) {
                    worker.execute {
                        synchronized(ModuleSettingsStore.transactionLock) {
                            services.add(service)
                            connectLocked(app)
                        }
                    }
                }
                override fun onServiceDied(service:XposedService) {
                    worker.execute {
                        synchronized(ModuleSettingsStore.transactionLock) {
                            services.remove(service)
                            connectLocked(app)
                        }
                    }
                }
            })
        }.onFailure { LogUtil.warn("LSPosed 配置服务注册失败: "+it.javaClass.simpleName) }
    }
    fun refresh(ctx:Context) {
        if(ctx.packageName!=ModuleIdentity.PACKAGE)return
        worker.execute { synchronized(ModuleSettingsStore.transactionLock) { connectLocked(ctx.applicationContext ?: ctx) } }
    }
    private fun connectLocked(ctx:Context) {
        runCatching { connect(ctx) }.onFailure { remote=null;LogUtil.warn("框架配置连接失败: "+it.javaClass.simpleName) }
    }
    private fun connect(ctx:Context) {
        // Direct Boot service callback must not access credential-protected data.
        remote=null
        if(!unlocked(ctx))return
        val supported=services.filter { runCatching {
            it.frameworkProperties and XposedService.PROP_CAP_REMOTE != 0L
        }.getOrDefault(false) }
        val service=supported.singleOrNull() ?: return
        remote=runCatching { service.getRemotePreferences(RemoteConfigPolicy.GROUP) }.getOrNull() ?: return
        val prefs=ModuleSettingsStore.prefs(ctx)
        val existing=runCatching { remote?.all?.let(RemoteConfigPolicy::decode) }.getOrNull()
        lastRevision=maxOf(lastRevision,existing?.revision ?: 0L)
        if(existing!=null && prefs.all.isEmpty() && !ModuleSettingsStore.adoptRemoteIfEmpty(prefs,existing))return
        // A pristine installation must not publish an empty configured
        // replica before the old target's one-time import can run.
        if(prefs.all.isEmpty() && existing==null)return
        // Existing local app settings win over a replica; a restored empty
        // configuration retains its revision and is a real snapshot.
        val local=prefs.all[RemoteConfigPolicy.REVISION] as? Long ?: 0L
        if(local<=0L || existing!=null && (existing.revision>local ||
                existing.revision==local && existing.values!=SettingsTransaction.snapshot(prefs.all))) {
            val next=RemoteConfigPolicy.nextRevision(local,lastRevision)
            if(!prefs.edit().putLong(RemoteConfigPolicy.REVISION,next).commit())return
        }
        val changed=existing?.revision!=(prefs.all[RemoteConfigPolicy.REVISION] as? Long) ||
            existing?.values!=SettingsTransaction.snapshot(prefs.all)
        if(publishLocked(ctx,prefs) && changed)ModuleSettingsStore.notifyChanged(ctx)
    }
    /** Called under the existing configuration transaction lock. */
    fun publishLocked(ctx:Context,prefs:SharedPreferences):Boolean {
        if(ctx.packageName!=ModuleIdentity.PACKAGE)return false
        val target=remote ?: return false
        val current=prefs.all
        val revision=current[RemoteConfigPolicy.REVISION] as? Long ?: return false
        val encoded=RemoteConfigPolicy.encode(current,revision)
        if(RemoteConfigPolicy.decode(encoded)==null)return false
        return runCatching {
            val previous=RemoteConfigPolicy.decode(target.all)
            if(previous!=null && previous.revision==revision && previous.values==SettingsTransaction.snapshot(current))return@runCatching true
            if(previous!=null && previous.revision>=revision)return@runCatching false
            val edit=target.edit().clear()
            for((key,value) in encoded)when(value) {
                is Boolean->edit.putBoolean(key,value)
                is Int->edit.putInt(key,value)
                is Float->edit.putFloat(key,value)
                is Long->edit.putLong(key,value)
            }
            edit.commit().also { ok->
                if(ok) { lastRevision=revision;LogUtil.info("框架配置: 已发布 revision="+revision) }
                else LogUtil.warn("框架配置: 发布失败；保留本地配置")
            }
        }.onFailure { LogUtil.warn("框架配置: 暂不可用 "+it.javaClass.simpleName) }.getOrDefault(false)
    }
}
