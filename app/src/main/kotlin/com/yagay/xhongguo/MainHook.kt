package com.yagay.xhongguo

import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface
import com.yagay.xhongguo.hooks.Hooks
import com.yagay.xhongguo.hooks.OfficialPlaybackProbe
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method

class MainHook : XposedModule() {

    companion object {
        private const val TAG = "ZongHe"
        @Volatile private var currentProcessName: String = ""
        private const val DEMO_PACKAGE = ModuleIdentity.PACKAGE

        private val TARGET_PACKAGES = setOf(
            "com.phoenix.read",
        )
    }

    override fun onModuleLoaded(param: XposedModuleInterface.ModuleLoadedParam) {
        currentProcessName = param.processName ?: ""
        // Direct logcat evidence must precede the asynchronous file logger.\n        Log.i(TAG, "XH_BOOT moduleLoaded process=${param.processName} system=${param.isSystemServer}")\n        if (!param.isSystemServer) runCatching { LogUtil.init(param.processName) }\n            .onFailure { Log.e(TAG, "XH_BOOT logger init failed", it) }
        LogUtil.info("══════════ 模块加载 ══════════")
        LogUtil.info("进程=${param.processName} | systemServer=${param.isSystemServer}")
        LogUtil.info("框架=${frameworkName} v${frameworkVersion} | API=${apiVersion}")
        LogUtil.info("日志文件=${LogUtil.getFilePath()}")
        LogUtil.info("══════════════════════════════")
        log(Log.INFO, TAG, "模块已加载 | 进程=${param.processName} | API=${apiVersion}")

        // Update checks belong to the standalone module process, never the video host.
        // Keep playback process initialization free of update network/UI work.
        if (param.isSystemServer || currentProcessName != DEMO_PACKAGE) return
        try {
            val ver = BuildConfig.VERSION_NAME.substringBefore(' ').substringBefore('(')
            LogUtil.info("更新检查启动 | 当前版本=$ver")
            UpdateChecker.checkUpdate(ver) { latest ->
                if (latest != null) {
                    LogUtil.info("发现新版本 $latest（当前 $ver）")
                    Hooks.showUpdateDialogIfAvailable()
                } else if (UpdateChecker.lastError != null) {
                    LogUtil.warn("更新检查失败: ${UpdateChecker.lastError}")
                }
            }
        } catch (e: Exception) {
            LogUtil.error("更新检查启动失败", e)
        }
    }

    override fun onPackageLoaded(param: XposedModuleInterface.PackageLoadedParam) {
        val pkg = param.packageName
        if (pkg !in TARGET_PACKAGES && pkg != DEMO_PACKAGE) return
        Log.i(TAG, "XH_BOOT packageLoaded package=$pkg process=$currentProcessName")

        LogUtil.info("onPackageLoaded: $pkg | first=${param.isFirstPackage}")
        val cl = param.defaultClassLoader
        if (cl == null) { LogUtil.warn("defaultClassLoader=null"); return }

        if (pkg == DEMO_PACKAGE) {
            LogUtil.info("  → 安装演示 Hook")
            try { Hooks.installDemoHooks(this, cl); LogUtil.info("  ✓ 完成") }
            catch (e: Exception) { LogUtil.error("演示 Hook 失败", e) }
        }
        if (pkg in TARGET_PACKAGES) {
            if(!webViewSandbox())runCatching {
                val raw=getRemotePreferences(RemoteConfigPolicy.GROUP).all
                val values=RemoteConfigPolicy.decode(raw)?.values ?:return@runCatching
                com.yagay.xhongguo.hooks.HostHotfixPolicy.early(this,cl,pkg,values)
            }.onFailure { LogUtil.warn("热更新早期配置不可用，等待包就绪 "+it.javaClass.simpleName) }
            LogUtil.info("  → 目标包，等待 onPackageReady")
        }
    }

    private fun webViewSandbox()=currentProcessName.let { proc->
        proc.contains(":sandboxed_process") || proc.contains(":privileged_process") || proc.contains(":renderer")
    }

    override fun onPackageReady(param: XposedModuleInterface.PackageReadyParam) {
        val pkg = param.packageName
        if (pkg !in TARGET_PACKAGES && pkg != DEMO_PACKAGE) return\n        Log.i(TAG, "XH_BOOT packageReady package=$pkg process=$currentProcessName")

        LogUtil.info("onPackageReady: $pkg")
        LogUtil.info("  classLoader=${param.classLoader}")
        LogUtil.info("  appComponentFactory=${param.appComponentFactory}")

        if (pkg in TARGET_PACKAGES) {

            val proc = currentProcessName
            if (webViewSandbox()) {
                LogUtil.info("  → WebView 沙箱/渲染进程，跳过 UI 业务 Hook | process=$proc")
                return
            }
            LogUtil.info("  → 安装业务 Hook | process=$proc | main=${proc == pkg}")
            try {
                Log.i(TAG, "XH_BOOT businessHooks begin package=$pkg")\n                Hooks.installBusinessHooks(this, param.classLoader, pkg)\n                Log.i(TAG, "XH_BOOT businessHooks completed package=$pkg")
                LogUtil.info("  ✓ 业务 Hook 安装完成")
            } catch (e: Exception) {
                Log.e(TAG, "XH_BOOT businessHooks failed package=$pkg", e)\n                LogUtil.error("业务 Hook 安装失败", e)
            }
            // Independent of playback/UI modifications and the master toggle.
            // On-demand, passive metadata probes never alter requests or bodies.
            try {
                val app = try {
                    Class.forName("android.app.ActivityThread")
                        .getDeclaredMethod("currentApplication").invoke(null)
                        as? android.content.Context
                } catch (_: Throwable) { null }
                if (app != null) OfficialPlaybackProbe.attach(app.applicationContext)
                val version = try {
                    @Suppress("DEPRECATION")
                    app?.packageManager?.getPackageInfo(pkg, 0)?.versionName ?: "unknown"
                } catch (_: Throwable) { "unknown" }
                OfficialPlaybackProbe.install(this, param.classLoader, pkg, version)
            } catch (e: Throwable) {
                LogUtil.error("HGPROBE install failed", e)
            }
        }
    }

    override fun onSystemServerStarting(param: XposedModuleInterface.SystemServerStartingParam) {
        LogUtil.info("system_server 启动")
        com.yagay.xhongguo.hooks.SystemAudioActivity.install()
        com.yagay.xhongguo.hooks.SeriesStartingWindow.install(this, param.classLoader)
    }

    override fun onHotReloading(param: XposedModuleInterface.HotReloadingParam): Boolean {
        // The framework cannot atomically replace native media ownership,
        // existing listeners and app-owned tasks. Fail closed until full teardown
        // is device-tested rather than leaving two active module generations.
        LogUtil.warn("暂不安全支持热重载，请重启目标进程（系统框架需重启）")
        return false
    }

    override fun onHotReloaded(param: XposedModuleInterface.HotReloadedParam) {
        LogUtil.info("热重载完成, 旧 hook=${param.oldHookHandles.size}")
        LogUtil.diagDump(true)
    }
}
