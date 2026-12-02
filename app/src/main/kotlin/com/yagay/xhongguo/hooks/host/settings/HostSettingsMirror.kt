package com.yagay.xhongguo.hooks

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.SettingsWriteDispatcher

/** Owns the provider observer and target-local compatibility mirror.
 * Configuration effects are applied through the single supplied callback. */
internal class HostSettingsMirror(private val main:Handler,private val reconcile:(Context)->Unit) {
    @Volatile var preferences:SharedPreferences?=null
        private set
    private var context:Context?=null
    private var observer:ContentObserver?=null
    @Volatile private var ready=false
    private var pending=false
    private var running=false
    private val syncTask=Runnable { synchronize() }
    @Synchronized fun attach(ctx:Context,mirror:Boolean):SharedPreferences {
        val app=ctx.applicationContext
        context=app
        val prefs=preferences ?: ModuleSettingsStore.prefs(app).also { preferences=it }
        if(app.packageName==TargetNames.CN_PACKAGE || app.packageName==TargetNames.OVERSEA_PACKAGE) {
            register(app)
            if(mirror && !running && (!ready || observer==null)) {
                ModuleSettingsStore.importIfEmpty(app,prefs.all)
                ready=ModuleSettingsStore.pullIntoTarget(app,prefs)
                if(ready)com.yagay.xhongguo.RuntimeStatus.report(app,"settings_sync")
            }
        }
        return prefs
    }
    private fun register(ctx:Context) {
        if(observer!=null)return
        val candidate=object:ContentObserver(main) {
            override fun onChange(selfChange:Boolean) {
                pending=true
                main.removeCallbacks(syncTask)
                main.postDelayed(syncTask,60L)
            }
        }
        runCatching {
            ctx.contentResolver.registerContentObserver(ModuleSettingsStore.URI,false,candidate)
            observer=candidate
        }.onFailure { LogUtil.warn("无法监听模块设置更新: "+it.message) }
    }
    private fun synchronize() {
        if(running || !pending)return
        val ctx=context ?: return
        val prefs=preferences ?: return
        pending=false
        running=true
        SettingsWriteDispatcher.submit({ModuleSettingsStore.pullIntoTarget(ctx,prefs)}) { ok->
            running=false;ready=ok
            if(ok)runCatching { reconcile(ctx) }.onFailure { LogUtil.warn("模块配置同步失败: "+it.message) }
            else LogUtil.warn("模块配置同步未成功，下次初始化重试")
            if(pending) { main.removeCallbacks(syncTask);main.post(syncTask) }
        }
    }
}
