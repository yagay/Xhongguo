package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.MotionEvent
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface

/** One observation per native Activity dispatch, including overriding
 * activities that call super. Blocked gestures cancel native delivery once. */
internal object HostTouchHooks {
    data class Bindings(val swipe:Boolean,val touch:Boolean)
    private val activeEvent=ThreadLocal<MotionEvent>()
    private val gestures=WeakIdentityStore<Activity,TopZoneGesture>()
    private fun decision(activity:Activity,event:MotionEvent,enabled:Boolean):TopZoneGesture.Decision {
        val action=when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->TopZoneGesture.Event.DOWN
            MotionEvent.ACTION_MOVE->TopZoneGesture.Event.MOVE
            MotionEvent.ACTION_UP->TopZoneGesture.Event.UP
            MotionEvent.ACTION_CANCEL->TopZoneGesture.Event.CANCEL
            else->TopZoneGesture.Event.OTHER
        }
        return gestures.getOrPut(activity) { TopZoneGesture() }
            .step(action,event.rawY,enabled,event.pointerCount==1,activity.resources.displayMetrics.density)
    }

    private fun dispatch(chain:XposedInterface.Chain,settings:()->RuntimeFeatureSettings,
                         legacyUi:LegacyUiController,settingsEntry:HostSettingsEntryController):Any? {
        val event=chain.getArg(0) as? MotionEvent
        val activity=chain.thisObject as? Activity
        val previous=activeEvent.get()
        val first=event!=null && previous!==event
        if(first)activeEvent.set(event)
        try {
            if(first && event!=null && activity!=null && !MessagePageBoundary.protected(activity)) {
                val state=settings()
                val decision=decision(activity,event,state.master && state.topZone)
                if(decision==TopZoneGesture.Decision.CONSUME)return true
                if(decision==TopZoneGesture.Decision.CANCEL_NATIVE) {
                    val cancel=MotionEvent.obtain(event)
                    cancel.action=MotionEvent.ACTION_CANCEL
                    activeEvent.set(cancel)
                    try {
                        observe(activity,cancel,settings,legacyUi,settingsEntry)
                        // Do not repeat the native invocation on an error.
                        chain.proceed(arrayOf<Any?>(cancel))
                        LogUtil.incr("topBlock")
                        return true
                    } finally { cancel.recycle() }
                }
                val mode=if(state.master)state.landscapeDoubleTapMode else com.yagay.xhongguo.VideoGesturePolicy.OFFICIAL
                val landscape=FeatureFaultGuard.prepare("landscape-window-double-tap") {
                    LandscapeGestureFallback.decide(activity,event,mode)
                }
                if(landscape==LandscapeGestureFallback.Decision.CONSUME)return true
                if(landscape==LandscapeGestureFallback.Decision.CANCEL_NATIVE) {
                    val cancel=MotionEvent.obtain(event)
                    cancel.action=MotionEvent.ACTION_CANCEL
                    activeEvent.set(cancel)
                    try {
                        observe(activity,cancel,settings,legacyUi,settingsEntry)
                        chain.proceed(arrayOf<Any?>(cancel))
                    } finally { cancel.recycle() }
                    FeatureFaultGuard.run("landscape-window-double-tap-action") {
                        VideoDoubleTapDispatch.fromLandscapeWindow(activity,event,mode)
                    }
                    return true
                }
                observe(activity,event,settings,legacyUi,settingsEntry)
            }
            return chain.proceed()
        } finally {
            if(first) {
                if(previous==null)activeEvent.remove() else activeEvent.set(previous)
            }
        }
    }
    private fun observe(activity:Activity,event:MotionEvent,settings:()->RuntimeFeatureSettings,
                        legacyUi:LegacyUiController,settingsEntry:HostSettingsEntryController) {
        if(settings().master)FeatureFaultGuard.run("touch-budget") { UiWorkBudget.touch(activity,event) }
        FeatureFaultGuard.run("touch-tab") { legacyUi.observeNativeTabTouch(event,activity) }
        FeatureFaultGuard.run("touch-timeline") { PlayerTimelineOverlay.observeTouch(activity,event) }
        FeatureFaultGuard.run("touch-settings") { settingsEntry.observeVideoLongPress(event,activity) }
    }
    fun install(module:MainHook,classLoader:ClassLoader,audit:HookBindingAudit,
                settings:()->RuntimeFeatureSettings,legacyUi:LegacyUiController,settingsEntry:HostSettingsEntryController):Bindings {
        var swipe=false
        var bound=false
        val registrar=NativeHookRegistrar(module,audit)
        try {
            val c=Class.forName("androidx.swiperefreshlayout.widget.SwipeRefreshLayout",false,classLoader)
            swipe=registrar.exact(c.getDeclaredMethod("onInterceptTouchEvent",MotionEvent::class.java),"sw","sw") { chain ->
                val view=chain.thisObject as? android.view.View
                val owner=view?.context?.let(MessagePageBoundary::activity)
                if(settings().master && settings().refresh && owner!=null &&
                    NativeBusinessResolver.knownPage(owner.javaClass)==NativeBusinessResolver.Page.FEED &&
                    !MessagePageBoundary.protected(owner))false else chain.proceed()
            }
        } catch(e:Exception) { LogUtil.warn("SwipeRefreshLayout 未找到: $e") }

        try {
            val c = Class.forName("android.app.Activity", false, classLoader)
            bound=registrar.exact(c.getDeclaredMethod("dispatchTouchEvent",MotionEvent::class.java),"touch-dispatch","tz2") { chain ->
                dispatch(chain,settings,legacyUi,settingsEntry)
            }
            LogUtil.info("  ✓ dispatchTouch + native long-press menu observer")
        } catch (e: Exception) { LogUtil.error("tz2", e) }

        // Full-series playback uses different Activity classes from the home feed.
        // Some override dispatchTouchEvent without calling Activity.super, so the
        // generic Activity observer never sees their long-press gestures.
        try {
            val candidates=listOf(NativeBusinessResolver.MAIN,LandscapePlaybackControls.OWNER)+NativeBusinessResolver.seriesWindowActivities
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
                    if(registrar.exact(method,"touch-dispatch","xh_fullseries_touch_" + hooked.size) { chain ->
                        dispatch(chain,settings,legacyUi,settingsEntry)
                    })bound=true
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
