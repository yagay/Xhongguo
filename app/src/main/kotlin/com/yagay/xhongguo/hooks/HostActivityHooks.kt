package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.os.Handler
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.UpdateChecker
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Activity lifecycle/launch routes; one native invocation per callback.
 * Host-specific UI reconciliation is supplied separately from the event hub. */
internal object HostActivityHooks {
    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar,
                mainHandler:Handler,settingsEntry:HostSettingsEntryController,
                current:()->Activity?,foreground:(Activity?)->Unit,
                entering:(Activity,Boolean)->Unit,entered:(Activity,Boolean)->Unit,
                pollUpdate:(Activity)->Unit,startPeriodicScan:()->Unit,stopPeriodicScan:()->Unit,
                refreshPause:(String)->Unit,refreshUi:(Activity)->Unit,
                blockLaunch:(Intent?)->Boolean):Boolean {
        var resumeInstalled=false
        try {
            val c = Class.forName("android.app.Activity", false, classLoader)
            module.hook(c.getDeclaredMethod("onCreate", android.os.Bundle::class.java)).setId("oc").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                LogUtil.incr("onCreate")
                val a = chain.thisObject as? Activity

                try {
                    if (a != null) {

                        entering(a,true)
                    }
                } catch (_: Exception) {}
                val result = chain.proceed()
                try { BackgroundSeriesTransitionGuard.onActivityCreated(a) }
                catch (e: Throwable) {
                    LogUtil.warn("后台切集守护: onCreate 诊断失败 " + e.message)
                }
                try {
                    if (a != null) {
                        entered(a,true)
                    }
                } catch (_: Exception) {}
                result
            })
            LogUtil.info("  ✓ onCreate")
            module.hook(c.getDeclaredMethod("onResume")).setId("or").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                LogUtil.incr("onResume")
                val a = chain.thisObject as? Activity
                foreground(a)
                if(a!=null)UiWorkBudget.navigation("activity-resume")

                settingsEntry.scheduleSettingsEntryInjection(a)

                try {
                    if (a != null) {
                        UpdateChecker.showUpdateDialogIfNeeded(a)
                        pollUpdate(a)
                    }
                } catch (_: Exception) {}
                try {
                    if (a != null) {
                        entering(a,false)
                    }
                } catch (_: Exception) {}
                val result = chain.proceed()
                try {
                    if (a != null) {
                        val preserveBackground =
                            BackgroundSeriesTransitionGuard.onActivityResumed(a)
                        PlaybackEventHub.resumed(a,preserveBackground)
                        entered(a,false)
                    }
                } catch (_: Exception) {}
                mainHandler.postDelayed({
                    if (a == null || current() !== a || a.isDestroyed ||
                        a.isFinishing || !a.hasWindowFocus()) return@postDelayed
                    refreshUi(a)
                }, 400)
                startPeriodicScan()
                mainHandler.postDelayed({ LogUtil.diagDump(false) },1200L)
                result
            })
            resumeInstalled=true
            LogUtil.info("  ✓ onResume")
            module.hook(c.getDeclaredMethod("onPause")).setId("op").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                val a = chain.thisObject as? Activity
                PlaybackEventHub.pausing(a)
                if (current() === a) stopPeriodicScan()
                val result = chain.proceed()
                mainHandler.postDelayed({
                    try {

                        if (a != null && a.hasWindowFocus() && !a.isFinishing) refreshPause("activity-onPause")
                    } catch (_: Throwable) {}
                }, 120L)
                result
            })
            LogUtil.info("  ✓ onPause")
            try {
                module.hook(c.getDeclaredMethod("onStop"))
                    .setId("xhSystemMediaActivityStop")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        PlaybackEventHub.stopping(chain.thisObject as? Activity)
                        val result = chain.proceed()
                        PlaybackEventHub.stopped(chain.thisObject as? Activity)
                        result
                    })
                LogUtil.info("  ✓ system media Activity.onStop observer")
            } catch (e: Throwable) {
                LogUtil.warn("  system media Activity.onStop Hook failed: " + e.message)
            }
            try {
                module.hook(c.getDeclaredMethod("onUserLeaveHint"))
                    .setId("systemMediaUserLeave")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        try {
                            val activity = chain.thisObject as? Activity
                            PlaybackEventHub.userLeave(activity)
                        } catch (e: Throwable) {
                            LogUtil.warn("系统媒体后台离开检测异常: " + e.message)
                        }
                        chain.proceed()
                    })
                LogUtil.info("  ✓ system MediaSession background lifecycle")
            } catch (e: Throwable) {
                LogUtil.warn("  system media leave Hook missing: " + e.message)
            }
            try {
                module.hook(c.getDeclaredMethod("onDestroy"))
                    .setId("inAppMiniActivityDestroy")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        (chain.thisObject as? Activity)?.let { activity ->
                            NativeNavigationIndex.clear(activity)
                            PlaybackEventHub.destroyed(activity)
                            if(current()===activity)foreground(null)
                        }
                        chain.proceed()
                    })
            } catch (e: Throwable) {
                LogUtil.warn("应用内小窗生命周期清理 Hook 未命中: " + e.message)
            }
            // Preserve both platform overload families, share the decision and event path.
            for((name,id) in listOf("startActivity" to "shoppingStartActivity",
                    "startActivityForResult" to "shoppingStartForResult"))registrar.methods(c,name,id) { chain->
                val intent=chain.getArg(0) as? Intent
                if(blockLaunch(intent)) {
                    LogUtil.incr("shoppingActivityIntentBlocked")
                    null
                } else {
                    FeatureFaultGuard.run("activity-launch-observation") {
                        val source=chain.thisObject as? Activity
                        InAppPlaybackContinuity.beforeLaunch(source,intent)
                        BackgroundSeriesTransitionGuard.onLaunchRequested(source,intent)
                    }
                    chain.proceed()
                }
            }
            LogUtil.info("  ✓ targeted shopping activity launch intercept")
        } catch (e: Exception) { LogUtil.error("lifecycle", e) }

        return resumeInstalled
    }
}
