package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Handler
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import com.yagay.xhongguo.LogUtil

/** Owns the system-bar leases only. Native player layout refresh is provided
 * by the verified compatibility adapter; unrelated navigation bits survive
 * status restoration. */
internal class SystemBarsController(
    private val main:Handler,
    private val settings:()->RuntimeFeatureSettings,
    private val names:()->TargetNames.Names,
    private val pkg:()->String,
    private val version:()->String?,
    private val context:()->Context?,
    private val current:()->Activity?,
    private val refreshNativeLayout:(Activity)->Unit
) {
    // Capture window state only when the module actually changes the status bar.
    private data class OriginalStatusBar(
        val flags: Int,
        val systemUiVisibility: Int,
        val color: Int,
        val cutoutMode: Int,
        val lightAppearance: Int,
        val wasVisible: Boolean?,
    )
    private val gOriginalStatusBars = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<Activity, OriginalStatusBar>()
    )
    private val gHiddenGestureBars = java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<Activity, Boolean>()
    )
    // View hierarchy scans run often; never read Settings.Secure per View.
    @Volatile private var gGestureNavigationCache: Boolean? = null


    private val gSavedTopMargins=java.util.Collections.synchronizedMap(
        java.util.WeakHashMap<View,LayoutLease<Int>>()
    )

    private var gLastWindowedMode:Boolean?=null
    fun invalidateNavigation() { gGestureNavigationCache=null }

    fun isGestureNavigation(ctx: Context?): Boolean {
        gGestureNavigationCache?.let { return it }
        if (ctx == null) return false
        val secureMode = try {
            android.provider.Settings.Secure.getInt(ctx.contentResolver, "navigation_mode", -1)
        } catch (_: Throwable) { -1 }
        val overlayMode = try {
            val resId = ctx.resources.getIdentifier("config_navBarInteractionMode", "integer", "android")
            if (resId != 0) ctx.resources.getInteger(resId) else -1
        } catch (_: Throwable) { -1 }
        val gestural = if (secureMode == 0 || secureMode == 1 ||
            overlayMode == 0 || overlayMode == 1) false
        else secureMode == 2 || overlayMode == 2
        gGestureNavigationCache = gestural
        return gestural
    }

    fun hasVerifiedUiProfile(): Boolean =
        TargetNames.isSupported(pkg(), version())

    /** System status/navigation bars use Android framework APIs, not
     * obfuscated resource IDs. Valid even in universal mode. */
    private fun canApplySystemBars(): Boolean =
        hasVerifiedUiProfile() || TargetNames.isUniversal(names())

    fun keepNativeNavigation(): Boolean =
        !hasVerifiedUiProfile() || !isGestureNavigation(context())

    private fun rememberOriginalStatusBar(act: Activity) {
        val window = act.window
        val decor = window.decorView
        synchronized(gOriginalStatusBars) {
            if (gOriginalStatusBars.containsKey(act)) return
            val light = if (Build.VERSION.SDK_INT >= 30) {
                decor.windowInsetsController?.systemBarsAppearance
                    ?.and(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS) ?: 0
            } else 0
            val visible = if (Build.VERSION.SDK_INT >= 30) try {
                decor.rootWindowInsets?.isVisible(WindowInsets.Type.statusBars())
            } catch (_: Throwable) { null } else null
            gOriginalStatusBars[act] = OriginalStatusBar(
                flags = window.attributes.flags,
                systemUiVisibility = decor.systemUiVisibility,
                color = window.statusBarColor,
                cutoutMode = if (Build.VERSION.SDK_INT >= 28) window.attributes.layoutInDisplayCutoutMode else 0,
                lightAppearance = light,
                wasVisible = visible,
            )
        }
    }

    private fun isWindowedMode(act: Activity?): Boolean {
        if (act == null) return false
        try {
            if (Build.VERSION.SDK_INT >= 24 && act.isInMultiWindowMode) return true
            if (Build.VERSION.SDK_INT >= 26 && act.isInPictureInPictureMode) return true

            if (Build.VERSION.SDK_INT >= 30) {
                val current = act.windowManager.currentWindowMetrics.bounds
                val maximum = act.windowManager.maximumWindowMetrics.bounds
                if (maximum.width() > 0 && maximum.height() > 0) {
                    val widthReduced = current.width().toLong() * 100L < maximum.width().toLong() * 88L
                    val heightReduced = current.height().toLong() * 100L < maximum.height().toLong() * 88L
                    if (widthReduced || heightReduced) return true
                }
            }
        } catch (_: Throwable) {}
        return false
    }

    fun shouldHideStatusBar(): Boolean {
        return settings().master && settings().status
    }

    private fun updateSeriesMallTopMargin(act: Activity, statusHidden: Boolean) {
        // 'is7' is a known legacy resource, never touch it on a new APK.
        if (TargetNames.isUniversal(names())) return
        try {

            val topBarId = act.resources.getIdentifier("is7", "id", pkg())
            if (topBarId == 0) return
            val topBar = act.findViewById<View>(topBarId) ?: return
            val params = topBar.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            if (statusHidden) {
                synchronized(gSavedTopMargins) {
                    val now=params.topMargin
                    val original=gSavedTopMargins[topBar]?.baseline(params,now) { v,old,applied->if(v==applied)old else v } ?: now
                    gSavedTopMargins[topBar]=LayoutLease(params,original,0)
                }
                if(params.topMargin!=0)ViewLayoutMutation.heightMargins(topBar,params,params.height,0,null)
            } else {
                val lease=synchronized(gSavedTopMargins) { gSavedTopMargins.remove(topBar) } ?: return
                if(lease.matches(params)) {
                    val original=lease.baseline(params,params.topMargin) { v,old,applied->if(v==applied)old else v }
                    ViewLayoutMutation.heightMargins(topBar,params,params.height,original,null)
                }
            }
        } catch (_: Exception) {}
    }

    private fun applyWindowedTop(act: Activity) {
        if (!settings().master || !settings().status || !canApplySystemBars()) return
        try {
            rememberOriginalStatusBar(act)
            val window = act.window ?: return
            val decor = window.decorView

            fun applyOnce() {

                window.clearFlags(
                    WindowManager.LayoutParams.FLAG_FULLSCREEN or
                        WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS
                )
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                if (Build.VERSION.SDK_INT >= 28) {
                    val attrs = window.attributes
                    attrs.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
                    window.attributes = attrs
                }

                if (Build.VERSION.SDK_INT >= 30) {

                    @Suppress("DEPRECATION")
                    decor.systemUiVisibility = decor.systemUiVisibility and
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN.inv() and
                        View.SYSTEM_UI_FLAG_FULLSCREEN.inv() and
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY.inv()
                    // Preserve app-owned insets in windowed mode.
                    window.statusBarColor = Color.TRANSPARENT
                    decor.windowInsetsController?.apply {
                        setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
                        if (Build.VERSION.SDK_INT >= 35) {
                            setSystemBarsAppearance(
                                WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND,
                                WindowInsetsController.APPEARANCE_TRANSPARENT_CAPTION_BAR_BACKGROUND,
                            )
                        }
                        var topTypes = WindowInsets.Type.statusBars() or WindowInsets.Type.captionBar()
                        if (Build.VERSION.SDK_INT >= 34) {
                            topTypes = topTypes or WindowInsets.Type.systemOverlays()
                        }
                        hide(topTypes)
                        systemBarsBehavior =
                            WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    }
                } else {

                    @Suppress("DEPRECATION")
                    decor.systemUiVisibility = decor.systemUiVisibility or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    window.statusBarColor = Color.BLACK
                }
                decor.requestApplyInsets()
                updateSeriesMallTopMargin(act, true)
            }

            applyOnce()

            for (delay in longArrayOf(120L, 360L)) main.postDelayed({
                if (!act.isFinishing && !act.isDestroyed && current()===act && isWindowedMode(act) && settings().master && settings().status) {
                    applyOnce()
                    refreshNativeLayout(act)
                }
            }, delay)
        } catch (e: Throwable) {
            LogUtil.warn("apply windowed mode failed: $e")
        }
    }

    fun reapplyAfterWindowModeChange(
        act: Activity?,
        reason: String,
        refreshLayout: Boolean = true,
    ) {
        if (act == null || !settings().master) return
        for (delay in longArrayOf(0L, 180L)) main.postDelayed({
            if (act.isFinishing || act.isDestroyed || current()!==act || !settings().master) return@postDelayed
            val windowed = isWindowedMode(act)
            if (gLastWindowedMode != windowed) {
                gLastWindowedMode = windowed
                LogUtil.info("window mode -> ${if (windowed) "windowed" else "fullscreen"}, reason=$reason")
            }
            if (settings().status) applyCleanTop(act) else showStatusBar(act)
            if (settings().navBar) applyNavBar(act) else showNavBar(act)
            if (refreshLayout && !UiWorkBudget.busy()) refreshNativeLayout(act)
        }, delay)
    }

    fun applyCleanTop(act: Activity?) {
        if (act == null || !settings().master || !settings().status || !canApplySystemBars()) return
        if (isWindowedMode(act)) {
            applyWindowedTop(act)
            return
        }
        try {
            rememberOriginalStatusBar(act)
            val window = act.window ?: return
            val decor = window.decorView
            // Do not modify decorFitsSystemWindows; three-key navigation consumes insets.
            if (Build.VERSION.SDK_INT >= 28) {
                val attrs = window.attributes
                attrs.layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= 30) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                window.attributes = attrs
            }

            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
            window.addFlags(
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                    WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
            )
            window.statusBarColor = Color.TRANSPARENT

            if (Build.VERSION.SDK_INT >= 30) {
                decor.windowInsetsController?.apply {
                    hide(WindowInsets.Type.statusBars())
                    systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            }

            @Suppress("DEPRECATION")
            decor.systemUiVisibility = decor.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            decor.requestApplyInsets()
            updateSeriesMallTopMargin(act, true)
        } catch (_: Exception) {}
    }
    fun showStatusBar(act: Activity?) {
        if (act == null) return
        // When disabled, leave Hongguo's native status bar untouched.
        // The previous unconditional restoration removed LAYOUT_FULLSCREEN,
        // causing white icons on white and shifting the video header down.
        val saved = synchronized(gOriginalStatusBars) { gOriginalStatusBars.remove(act) } ?: return
        try {
            val window = act.window
            val decor = window.decorView
            val ownedFlags=WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS
            window.setFlags(saved.flags,ownedFlags)
            window.statusBarColor = saved.color
            if (Build.VERSION.SDK_INT >= 28) {
                val attrs = window.attributes
                attrs.layoutInDisplayCutoutMode = saved.cutoutMode
                window.attributes = attrs
            }
            @Suppress("DEPRECATION")
            run {
                val mask=View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                decor.systemUiVisibility=WindowFlagPolicy.restore(decor.systemUiVisibility,saved.systemUiVisibility,mask)
            }
            if (Build.VERSION.SDK_INT >= 30) {
                decor.windowInsetsController?.apply {
                    setSystemBarsAppearance(saved.lightAppearance,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
                    when (saved.wasVisible) {
                        true -> show(WindowInsets.Type.statusBars())
                        false -> hide(WindowInsets.Type.statusBars())
                        else -> Unit
                    }
                }
            }
            decor.requestApplyInsets()
            updateSeriesMallTopMargin(act, false)
        } catch (e: Throwable) {
            LogUtil.warn("restore original status bar failed: " + e)
        }
    }

    private fun applyBottomEdgeToEdge(act: Activity?, hideNavigationBar: Boolean) {
        if (act == null || !hideNavigationBar || isWindowedMode(act) ||
            !canApplySystemBars() || !isGestureNavigation(act)) return
        try {
            val decor = act.window.decorView
            if (Build.VERSION.SDK_INT >= 30) {
                decor.windowInsetsController?.hide(WindowInsets.Type.navigationBars())
            } else {
                @Suppress("DEPRECATION")
                run {
                    decor.systemUiVisibility = decor.systemUiVisibility or
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                }
            }
            synchronized(gHiddenGestureBars) { gHiddenGestureBars[act] = true }
            decor.requestApplyInsets()
        } catch (e: Throwable) {
            LogUtil.warn("gesture-only bar hide failed: " + e)
        }
    }


    fun applyNavBar(act: Activity?) {
        if (act == null) return
        if (!settings().master || !settings().navBar || !isGestureNavigation(act) ||
            !canApplySystemBars()) {
            showNavBar(act)
            return
        }
        applyBottomEdgeToEdge(act, true)
    }
    fun showNavBar(act: Activity?) {
        if (act == null) return
        val hiddenByModule = synchronized(gHiddenGestureBars) {
            gHiddenGestureBars.remove(act)
        } == true
        if (!hiddenByModule) return
        try {
            val decor = act.window.decorView
            if (Build.VERSION.SDK_INT >= 30) {
                decor.windowInsetsController?.show(WindowInsets.Type.navigationBars())
            } else {
                @Suppress("DEPRECATION")
                run {
                    decor.systemUiVisibility = decor.systemUiVisibility and
                        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION.inv()
                }
            }
            decor.requestApplyInsets()
        } catch (e: Throwable) {
            LogUtil.warn("restore gesture bar failed: " + e)
        }
    }



    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar,legacyUi:LegacyUiController) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?):Int =
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?) =
            registrar.constructors(clazz,hookId,block)
        try {
            val c = Class.forName("android.app.Activity", false, classLoader)
            module.hook(c.getDeclaredMethod("onWindowFocusChanged", Boolean::class.java))
                .setId("wf")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val focused = chain.getArg(0) as? Boolean == true
                    val result = chain.proceed()
                    if (focused) {
                        val a = chain.thisObject as? Activity
                        try {
                            if (settings().master && settings().status) applyCleanTop(a) else showStatusBar(a)
                            if (settings().master && settings().navBar) applyNavBar(a) else showNavBar(a)
                        } catch (_: Exception) {}
                    }
                    result
                })
            LogUtil.info("  ✓ winFocus")
        } catch (e: Exception) { LogUtil.error("wf", e) }

        try {
            val c = Class.forName("android.app.Activity", false, classLoader)
            ham(c, "onMultiWindowModeChanged", "multiWindow") { chain ->
                val result = chain.proceed()
                reapplyAfterWindowModeChange(chain.thisObject as? Activity, "multi-window")
                result
            }
            ham(c, "onPictureInPictureModeChanged", "pictureInPicture") { chain ->
                val result = chain.proceed()
                reapplyAfterWindowModeChange(chain.thisObject as? Activity, "picture-in-picture")
                result
            }
            ham(c, "onConfigurationChanged", "windowConfiguration") { chain ->
                val result = chain.proceed()
                reapplyAfterWindowModeChange(chain.thisObject as? Activity, "configuration")
                result
            }
            LogUtil.info("  ✓ window mode callbacks")
        } catch (e: Throwable) { LogUtil.warn("  window mode callbacks missing: $e") }

        val seriesActivityClasses = listOf(
            "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity",
            "com.dragon.read.component.shortvideo.impl.seriesdetail.ShortSeriesDetailActivity",
            "com.dragon.read.component.shortvideo.impl.albumdetail.VideoAlbumDetailActivity",
        )
        for ((classIndex, className) in seriesActivityClasses.withIndex()) {
            try {
                val c = Class.forName(className, false, classLoader)
                for (methodName in listOf(
                    "onCreate",
                    "onResume",
                    "onConfigurationChanged",
                    "onMultiWindowModeChanged",
                    "onPictureInPictureModeChanged",
                    "onWindowFocusChanged",
                )) {
                    ham(c, methodName, "seriesWindow_${classIndex}_$methodName") { chain ->
                        val result = chain.proceed()

                        val shouldRefreshLayout = methodName == "onConfigurationChanged" ||
                            methodName == "onMultiWindowModeChanged" ||
                            methodName == "onPictureInPictureModeChanged"
                        legacyUi.reapplySeriesPageState(
                            chain.thisObject,
                            "$className#$methodName",
                            refreshLayout = shouldRefreshLayout,
                        )
                        result
                    }
                }
                LogUtil.info("  ✓ series window tracker: $className")
            } catch (e: Throwable) {
                LogUtil.warn("  series window tracker missing: $className: $e")
            }
        }

        try {
            val className =
                "com.dragon.read.component.shortvideo.impl.v2.ShortSeriesSingleFragment"
            val c = Class.forName(className, false, classLoader)
            hac(c, "seriesFragmentCtor") { chain ->
                val result = chain.proceed()
                legacyUi.registerShortSeriesFragment(chain.thisObject)
                result
            }
            for (methodName in listOf(
                "onCreateContent",
                "onResume",
                "onConfigurationChanged",
                names().seriesFragmentRefreshMethod,
            )) {
                ham(c, methodName, "seriesFragment_$methodName") { chain ->
                    val result = chain.proceed()
                    legacyUi.registerShortSeriesFragment(chain.thisObject)
                    legacyUi.reapplySeriesPageState(
                        chain.thisObject,
                        "$className#$methodName",
                        refreshLayout = methodName != names().seriesFragmentRefreshMethod,
                    )
                    result
                }
            }
            LogUtil.info("  ✓ series fragment window tracker")
        } catch (e: Throwable) {
            LogUtil.warn("  series fragment window tracker missing: $e")
        }

        try {
            val c = Class.forName("com.dragon.read.base.ui.util.StatusBarUtil", false, classLoader)
            ham(c, "clearFullScreenFlag", "sbC") { chain ->
                val result = chain.proceed()
                if (shouldHideStatusBar()) {
                    val a = chain.getArg(0) as? Activity
                    main.post { applyCleanTop(a) }
                }
                result
            }
            ham(c, "hideStatusBar", "sbH") { chain ->
                val args=FeatureFaultGuard.prepare("status-bar-native-args") {
                    if(shouldHideStatusBar() && chain.args.size>=2 && chain.getArg(1)==false)
                        chain.args.toTypedArray().apply { this[1]=true }
                    else null
                }
                NativeHookRegistrar.proceed(chain,args)
            }

            ham(c, "getStatusHeight", "sbHeight") { chain ->
                if (shouldHideStatusBar()) 0 else chain.proceed()
            }
            LogUtil.info("  ✓ StatusBarUtil")
        } catch (e: Exception) { LogUtil.warn("  StatusBarUtil 未找到") }

        try {
            val c = Class.forName("com.bytedance.ies.uikit.statusbar.StatusBarUtils", false, classLoader)
            module.hook(c.getDeclaredMethod("getStatusBarHeight", Context::class.java))
                .setId("uikitStatusHeight")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    if (shouldHideStatusBar()) 0 else chain.proceed()
                })
            LogUtil.info("  ✓ UIKit StatusBarUtils")
        } catch (e: Exception) { LogUtil.warn("  UIKit StatusBarUtils 未找到: $e") }

    }

}

internal object WindowFlagPolicy {
    fun restore(current:Int,original:Int,ownedMask:Int)=
        (current and ownedMask.inv()) or (original and ownedMask)
}
