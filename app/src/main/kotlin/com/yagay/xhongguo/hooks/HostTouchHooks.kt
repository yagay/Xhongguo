package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.MotionEvent
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** One observation per native Activity dispatch, including overriding
 * activities that call super. Native consumption behavior remains unchanged. */
internal object HostTouchHooks {
    data class Bindings(val swipe:Boolean,val touch:Boolean)
    private val activeEvent=ThreadLocal<MotionEvent>()
    private var gTopZoneTracking = false
    private var gTopZoneActive = false
    private var gTopZoneStartY = 0f
    private const val TOP_ZONE_HEIGHT = 250


    private fun handleTopZoneEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev == null) return false
        try {
            when (ev.actionMasked) { 0 -> { val y = ev.rawY; if (y in 0f..TOP_ZONE_HEIGHT.toFloat()) { gTopZoneTracking = true; gTopZoneStartY = y; gTopZoneActive = false } else { gTopZoneTracking = false; gTopZoneActive = false }; return false } }
            if (gTopZoneTracking) { if (!gTopZoneActive && ev.actionMasked == 2) { if (ev.rawY - gTopZoneStartY > 60) gTopZoneActive = true }; if (gTopZoneActive) { if (ev.actionMasked == 1 || ev.actionMasked == 3) { gTopZoneTracking = false; gTopZoneActive = false }; return true }; if (ev.actionMasked == 1 || ev.actionMasked == 3) gTopZoneTracking = false }
        } catch (_: Exception) {}
        return false
    }


    private fun dispatch(chain:XposedInterface.Chain,settings:()->RuntimeFeatureSettings,
                         legacyUi:LegacyUiController,settingsEntry:HostSettingsEntryController,base:Boolean):Any? {
        val event=chain.getArg(0) as? MotionEvent
        val activity=chain.thisObject as? Activity
        val previous=activeEvent.get()
        val first=event!=null && previous!==event
        if(first)activeEvent.set(event)
        try {
            if(first) {
                if(settings().master)FeatureFaultGuard.run("touch-budget") { UiWorkBudget.touch(activity,event) }
                FeatureFaultGuard.run("touch-tab") { legacyUi.observeNativeTabTouch(event,activity) }
                FeatureFaultGuard.run("touch-timeline") { PlayerTimelineOverlay.observeTouch(activity,event) }
                FeatureFaultGuard.run("touch-settings") { settingsEntry.observeVideoLongPress(event,activity) }
            }
            if(base && settings().master && settings().topZone && handleTopZoneEvent(event))return true
            return chain.proceed()
        } finally {
            if(first) {
                if(previous==null)activeEvent.remove() else activeEvent.set(previous)
            }
        }
    }
    fun install(module:MainHook,classLoader:ClassLoader,audit:HookBindingAudit,names:TargetNames.Names,
                settings:()->RuntimeFeatureSettings,legacyUi:LegacyUiController,settingsEntry:HostSettingsEntryController):Bindings {
        var swipe=false
        var bound=false
        try { val c = Class.forName("androidx.swiperefreshlayout.widget.SwipeRefreshLayout", false, classLoader); module.hook(c.getDeclaredMethod("onInterceptTouchEvent", android.view.MotionEvent::class.java)).setId("sw").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (settings().master && settings().refresh) false else chain.proceed() }); swipe = true; LogUtil.info("  ✓ swipe") } catch (e: Exception) { LogUtil.warn("  SwipeRefreshLayout 未找到") }

        if (names.topZoneTouch.isNotBlank()) try { val c = Class.forName(names.topZoneTouch, false, classLoader); module.hook(c.getDeclaredMethod("onTouchEvent", android.view.MotionEvent::class.java)).setId("tz1").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (settings().master && settings().topZone && handleTopZoneEvent(chain.getArg(0) as? android.view.MotionEvent)) true else chain.proceed() }); LogUtil.info("  ✓ ${names.topZoneTouch}") } catch (e: Exception) { LogUtil.warn("  ${names.topZoneTouch} 未找到") }
        try {
            val c = Class.forName("android.app.Activity", false, classLoader)
            module.hook(c.getDeclaredMethod("dispatchTouchEvent", android.view.MotionEvent::class.java))
                .setId("tz2")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    dispatch(chain,settings,legacyUi,settingsEntry,true)
                })
            bound = true
            LogUtil.info("  ✓ dispatchTouch + native long-press menu observer")
        } catch (e: Exception) { LogUtil.error("tz2", e) }

        // Full-series playback uses different Activity classes from the home feed.
        // Some override dispatchTouchEvent without calling Activity.super, so the
        // generic Activity observer never sees their long-press gestures.
        try {
            val candidates = listOf(
                "com.dragon.read.pages.main.MainFragmentActivity",
                "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity",
                "com.dragon.read.component.shortvideo.impl.seriesdetail.ShortSeriesDetailActivity",
                "com.dragon.read.component.shortvideo.impl.albumdetail.VideoAlbumDetailActivity",
            )
            val hooked = HashSet<Class<*>>()
            for (className in candidates) {
                val clazz = try { Class.forName(className, false, classLoader) }
                    catch (_: Throwable) { continue }
                val method = try {
                    clazz.getMethod("dispatchTouchEvent", android.view.MotionEvent::class.java)
                } catch (_: Throwable) { null } ?: continue
                if (method.declaringClass == Activity::class.java ||
                    !hooked.add(method.declaringClass)) continue
                try {
                    module.hook(method)
                        .setId("xh_fullseries_touch_" + hooked.size)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            dispatch(chain,settings,legacyUi,settingsEntry,false)
                        })
                    LogUtil.info("  ✓ fullscreen touch " + method.declaringClass.name)
                } catch (e: Throwable) {
                    LogUtil.warn("  fullscreen touch hook failed: " + e.message)
                }
            }
        } catch (e: Throwable) {
            LogUtil.warn("全集长按监听初始化失败: " + e.message)
        }


        return Bindings(swipe,bound)
    }
}
