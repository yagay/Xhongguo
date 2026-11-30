package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.graphics.Color
import android.view.WindowManager
import android.view.WindowInsetsController
import android.widget.*
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.hooks.OfficialPlaybackProbe
import com.yagay.xhongguo.BuildConfig
import com.yagay.xhongguo.UpdateChecker
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

object Hooks {

    private val settingsMirror by lazy { HostSettingsMirror(mainHandler,::applyMirroredSettings) }
    private val gPrefs:SharedPreferences? get()=settingsMirror.preferences

    @Volatile private var runtimeSettings=RuntimeFeatureSettings.read(emptyMap<String,Any>())
    private val gMasterOn get()=runtimeSettings.master
    private val gStatusOn get()=runtimeSettings.status
    private val gControlOn get()=runtimeSettings.controls
    // Independent of the master switch, so a disabled module can still be opened.
    private val gVideoLongPressSettingsOn get()=runtimeSettings.longPress
    // Keep the app's other tabs and Android three-button navigation untouched.
    private val gDisableShoppingMall get()=runtimeSettings.shoppingMall
    private val gMiniPlayerOn get()=PlaybackRuntimeConfig.current().videoMini
    private val gSystemMediaOn get()=PlaybackRuntimeConfig.current().background
    private val gPlayerOn get()=runtimeSettings.player
    private val gAdOn get()=runtimeSettings.ads
    private val gVipOn get()=runtimeSettings.vip
    private val gVipIconOn get()=runtimeSettings.vipIcon
    private fun adEnabled(category: com.yagay.xhongguo.AdCleanupPolicy.Category): Boolean =
        AdCleanupSettings.enabled(gMasterOn, gAdOn, category)
    private val gRefreshOff get()=runtimeSettings.refresh
    private val gTopZoneOn get()=runtimeSettings.topZone
    private val gNavBarOff get()=runtimeSettings.navBar
    private val gProgressOff get()=runtimeSettings.progress
    private val gRestoreControlsOnPause get()=runtimeSettings.restorePause
    private val gMaxQualityOn get()=runtimeSettings.maxQuality

    private val gDefaultSpeedOn get()=runtimeSettings.defaultSpeedOn
    private val gDefaultSpeed get()=runtimeSettings.speed
    private val gDisableDoubleTapOn get()=runtimeSettings.doubleTap && doubleTapBindingReady

    private val gOledProtectOn get()=runtimeSettings.oled && oledBindingReady

    private val gNotificationMenuOn get()=runtimeSettings.notification

    private val gDownloadLimitUnlimitOn get()=runtimeSettings.downloadUnlimited
    private const val DOWNLOAD_LIMIT_PREF = "download_limit_unlimit"
    private const val DOWNLOAD_LIMIT_EPISODE_PREF = "download_limit_one_day_episode"
    private const val DOWNLOAD_LIMIT_SERIES_PREF = "download_limit_one_day_series"
    private const val DOWNLOAD_LIMIT_TOTAL_PREF = "download_limit_total_series"
    private const val DOWNLOAD_LIMIT_AB_KEY = "video_download_limit_expansion_v711"
    private val gDownloadOneDayEpisode get()=runtimeSettings.dailyEpisode
    private val gDownloadOneDaySeries get()=runtimeSettings.dailySeries
    private val gDownloadTotalSeries get()=runtimeSettings.totalSeries
    private var gCurrentActivity: Activity? = null

    @Volatile private var gNames: TargetNames.Names = TargetNames.CN
    @Volatile private var gPkg = TargetNames.CN_PACKAGE
    @Volatile private var gTargetVersionName = "未知"
    @Volatile private var gTargetVersionCode = -1L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appCtx: Context? = null

    private var gTopZoneTracking = false
    private var gTopZoneActive = false
    private var gTopZoneStartY = 0f
    private const val TOP_ZONE_HEIGHT = 250

    /**
     * Settings from the module app are authoritative. Import legacy target prefs
     * on first use, mirror back to the target XML for the download-process reader,
     * and refresh runtime fields when the app resumes or the provider changes.
     */
    private var hookInitializationObserved = false
    private var nativeContractObserved = false
    private var doubleTapBindingReady = false
    private var oledBindingReady = false
    private var maxQualityBindingCount = 0
    private var speedBindingReady = false
    private var swipeBindingReady = false
    private var longPressBindings = 0
    private var touchBindingReady = false
    private var resumeBindingReady = false
    private fun reportHookStatus(ctx: Context) {
        if (hookInitializationObserved) {
            com.yagay.xhongguo.RuntimeStatus.report(ctx, "hook_init")
            com.yagay.xhongguo.FeatureAvailabilityRegistry.report(ctx)
        }
        if (nativeContractObserved) com.yagay.xhongguo.RuntimeStatus.report(ctx, "native_contract")
        if (NativePlaybackHooks.installedTransportCount > 0)
            com.yagay.xhongguo.RuntimeStatus.report(ctx, "native_transport")
    }
    private data class AppliedSettings(val values:Map<String,*>,val profile:String,val doubleTap:Boolean,val oled:Boolean)
    @Volatile private var appliedSettings:AppliedSettings?=null
    @Volatile private var reconciledSettings:Map<String,*>?=null
    private fun initPrefs(ctx: Context,mirror:Boolean=true) {
        DexContractDiscovery.attach(ctx)
        reportHookStatus(ctx)
        val prefs=settingsMirror.attach(ctx,mirror)

        // onPackageReady may happen before ActivityThread.currentApplication
        // exists. Activity.onCreate/onResume always call initPrefs once a real
        // Context is available, so attach the passive probe at this point.
        // It remains independent of the master feature switch.
        OfficialPlaybackProbe.attach(ctx.applicationContext)
        val snapshot=AppliedSettings(prefs.all.toMap(),gNames.profileId,doubleTapBindingReady,oledBindingReady)
        val previous=appliedSettings
        if(previous==snapshot)return
        FeatureTrace.initialize(ctx,prefs)
        val changed=if(previous==null)emptySet() else RuntimeSettingsDelta.changed(previous.values,snapshot.values)
        val full=previous==null || previous.profile!=snapshot.profile || "master_on" in changed
        runtimeSettings=RuntimeFeatureSettings.read(snapshot.values)
        val configured=RuntimeSettingsDelta.configure(changed,full)
        RuntimeSettingsEngine.configure(ctx,RuntimeSettingsValues(snapshot.values),runtimeSettings,configured,full)

        // The generic View/Window and Android navigation hooks have no
        // dependence on old obfuscated IDs. Only unsafe hardcoded navigation
        // and toolbar substitutions are guarded at their call sites.
        // Never silently disable user-selected feature preferences based on
        // a missing legacy compatibility entry.
        appliedSettings=snapshot
        if(reconciledSettings==null)reconciledSettings=snapshot.values
    }

    private fun applyMirroredSettings(context:Context) {
        com.yagay.xhongguo.RuntimeStatus.report(context,"settings_sync")
        val before=reconciledSettings
        val previousHiddenControls=gMasterOn && gControlOn
        val previousHiddenPlayer=gMasterOn && gPlayerOn
        val previousQuality=gMaxQualityOn
        val previousRestore=gRestoreControlsOnPause
        initPrefs(context,mirror=false)
        val after=appliedSettings?.values ?: return
        val delta=if(before==null)setOf("master_on") else RuntimeSettingsDelta.changed(before,after)
        val groups=RuntimeSettingsDelta.groups(delta)
        if(RuntimeSettingsDelta.Group.CLEANUP in groups) {
            // Reconcile only stale claims on the next scan; do not flash every
            // already hidden control when an unrelated option changes.
            if(!gMasterOn || !PlayerControlCleaner.active())PlayerControlCleaner.restore()
            if(!previousRestore && gRestoreControlsOnPause)legacyUi.refreshVideoPauseState("module-settings",legacyUi.gVideoPaused)
            legacyUi.invalidateMineScan()
            if(legacyUi.isShoppingMallDisabled()) {
                legacyUi.invalidateShoppingScan()
                mainHandler.post { legacyUi.scanShoppingTabIfNeeded(gCurrentActivity,force=true) }
            } else legacyUi.restoreShoppingTabViews()
            // Compare persisted old flags too: an Activity resume may already
            // have applied the new snapshot before the observer callback.
            val wasControls=previousHiddenControls || (before?.get("master_on")==true && before["control_hide"]==true)
            val wasPlayer=previousHiddenPlayer || (before?.get("master_on")==true && before["player_bar"]==true)
            if(!gMasterOn || (wasControls && !gControlOn)) {
                legacyUi.restoreAllSavedViews()
                legacyUi.restoreShortVideoNativeControls()
                legacyUi.setVideoToolbarsVisible(true)
                legacyUi.restoreNativeBottomWindowColor(gCurrentActivity)
            } else if(wasPlayer && !gPlayerOn) {
                legacyUi.restoreShortVideoNativeControls()
                legacyUi.setVideoToolbarsVisible(true)
            }
            legacyUi.applyToCurrent()
        }
        if(RuntimeSettingsDelta.Feature.PRESENTATION.affected(delta) && "mini_audio_bar_theme" in delta)InAppAudioBar.refresh()
        if(RuntimeSettingsDelta.Group.WINDOW in groups)gCurrentActivity?.let { activity ->
            if(gMasterOn && gStatusOn)applyCleanTop(activity) else showStatusBar(activity)
            if(gMasterOn && gNavBarOff)applyNavBar(activity) else showNavBar(activity)
        }
        if(RuntimeSettingsDelta.Group.NOTIFICATION in groups)createNotification(context)
        if(RuntimeSettingsDelta.Group.QUALITY in groups) {
            if((previousQuality || before?.get("max_quality")==true) && !gMaxQualityOn)NativePlaybackQuality.reset()
            if(gMasterOn && gMaxQualityOn)legacyQuality.applyHighestToKnownEngines()
        }
        if(RuntimeSettingsDelta.Group.SPEED in groups)scheduleDefaultSpeedApply("module-settings")
        reconciledSettings=after
        LogUtil.info("模块 App 配置已同步到红果进程 groups="+groups.joinToString(","))
    }

    private fun savePref(key:String,value:Boolean,context:Context?=appCtx ?: gCurrentActivity?.applicationContext) {
        val ctx=context ?: return
        val editor=gPrefs?.edit() ?: return
        ModuleSettingsStore.writeBoolean(editor,key,value)
        if(key==DOWNLOAD_LIMIT_PREF || key=="master_on") {
            if(!editor.commit()) { LogUtil.warn("设置保存失败 key="+key);return }
        } else editor.apply()
        if(!ModuleSettingsStore.pushFromTarget(ctx,key,value))
            LogUtil.warn("设置同步: 模块 Provider 暂不可用 key="+key)
        if(android.os.Looper.myLooper()==mainHandler.looper)applyMirroredSettings(ctx)
        else mainHandler.post { applyMirroredSettings(ctx) }
    }

    private val speedController=PlayerSpeedController(
        { defaultSpeedEnabledNow() },{ gDefaultSpeed },{ TargetNames.isUniversal(gNames) },{ gCurrentActivity }
    )
    private fun defaultSpeedPercent()=PlayerSpeedController.percent(gDefaultSpeed)
    private fun defaultSpeedEnabledNow()=gMasterOn && gDefaultSpeedOn
    private fun scheduleDefaultSpeedApply(reason:String)=speedController.schedule(reason)


    private fun legacySettingsFile():java.io.File {
        val dir=runCatching { appCtx?.applicationInfo?.dataDir }.getOrNull() ?: "/data/user/0/$gPkg"
        return java.io.File(dir,"shared_prefs/lspilot_kejiyu.xml")
    }
    private fun downloadUnlimitEnabledNow():Boolean {
        val values=LegacyPreferenceSnapshot.read(legacySettingsFile())
        return (values["master_on"] as? Boolean ?: gMasterOn) &&
            (values[DOWNLOAD_LIMIT_PREF] as? Boolean ?: gDownloadLimitUnlimitOn)
    }
    private fun currentDownloadLimitValues():Triple<Int,Int,Int> {
        val values=LegacyPreferenceSnapshot.read(legacySettingsFile())
        fun clean(key:String,default:Int)=(values[key] as? Int ?: default).coerceIn(1,999_999_999)
        return Triple(clean(DOWNLOAD_LIMIT_EPISODE_PREF,gDownloadOneDayEpisode),
            clean(DOWNLOAD_LIMIT_SERIES_PREF,gDownloadOneDaySeries),
            clean(DOWNLOAD_LIMIT_TOTAL_PREF,gDownloadTotalSeries))
    }

    private fun customDownloadLimitJson(): String {
        val (episode, series, total) = currentDownloadLimitValues()
        return "{\"one_day_max_episode_limit\":" + episode +
            ",\"one_day_max_series_limit\":" + series +
            ",\"total_max_series_limit\":" + total + "}"
    }

    private fun overwriteDownloadLimitObject(obj: Any?): Boolean {
        // a/b/c are old obfuscated data fields; never alter an unknown
        // class layout simply because the fields happen to be integers.
        if (TargetNames.isUniversal(gNames) || obj == null) return false
        val (episode, series, total) = currentDownloadLimitValues()
        val values = mapOf("a" to episode, "b" to series, "c" to total)
        return try {
            var changed = false
            for ((name, value) in values) {
                try {
                    val f = obj.javaClass.getDeclaredField(name)
                    if (f.type == Int::class.javaPrimitiveType) {
                        f.isAccessible = true
                        f.setInt(obj, value)
                        changed = true
                    }
                } catch (_: Throwable) {}
            }
            changed
        } catch (_: Throwable) { false }
    }
    private fun publishNativeEngine(engine: Any, action: String, activity: Activity?) {
        PlaybackEventHub.publish(engine,action,activity)
        if (action == "play") com.yagay.xhongguo.RuntimeStatus.report(activity ?: appCtx, "playback")
        if (TargetNames.isUniversal(gNames)) {
            if (gCurrentActivity === activity) {
                when(PlaybackEventKind.from(action)) {
                    PlaybackEventKind.PLAY -> {
                        legacyUi.setVideoPaused(false,"confirmed-native-engine")
                        scheduleDefaultSpeedApply("confirmed-native-engine")
                    }
                    PlaybackEventKind.PAUSE,PlaybackEventKind.STOP -> legacyUi.setVideoPaused(true,"confirmed-native-engine")
                    else->Unit
                }
            }
            if(action=="play")NativePlaybackQuality.observe(engine)
        }
    }

    private fun observeNativeEngine(engine: Any?, action: String, activity: Activity?) {
        NativePlaybackSession.observe(engine, action, activity, { gCurrentActivity }, ::publishNativeEngine)
    }

    /**
     * 0 = three-button, 1 = two-button, 2 = gesture navigation.
     * Use both secure settings and framework overlay: if either indicates
     * buttons, preserve the button bar. Unknown modes are treated as buttons.
     */
    private val legacyUi:LegacyUiController by lazy {
        LegacyUiController(mainHandler,{runtimeSettings},{gNames},{gPkg},{gCurrentActivity},
            {systemBars.keepNativeNavigation()},
            { a,reason,refresh->systemBars.reapplyAfterWindowModeChange(a,reason,refresh) })
    }
    private val systemBars:SystemBarsController by lazy { SystemBarsController(mainHandler,{ runtimeSettings },{ gNames },
        { gPkg },{ gTargetVersionName },{ appCtx ?: gCurrentActivity },{ gCurrentActivity },legacyUi::refreshShortVideoWindowLayout) }
    private fun isGestureNavigation(ctx:Context?)=systemBars.isGestureNavigation(ctx)
    private fun hasVerifiedUiProfile()=systemBars.hasVerifiedUiProfile()
    private fun keepNativeNavigation()=systemBars.keepNativeNavigation()
    private fun shouldHideStatusBar()=systemBars.shouldHideStatusBar()
    private fun applyCleanTop(act:Activity?)=systemBars.applyCleanTop(act)
    private fun showStatusBar(act:Activity?)=systemBars.showStatusBar(act)
    private fun applyNavBar(act:Activity?)=systemBars.applyNavBar(act)
    private fun showNavBar(act:Activity?)=systemBars.showNavBar(act)
    private fun reapplyAfterWindowModeChange(act:Activity?,reason:String,refreshLayout:Boolean=true)=
        systemBars.reapplyAfterWindowModeChange(act,reason,refreshLayout)

    private val legacyQuality by lazy { LegacyQualityController({gNames},{gMasterOn && gMaxQualityOn}) }

    private fun createNotification(ctx:Context)=ModuleShortcutNotification.publish(ctx,gNotificationMenuOn,gMasterOn,gPkg)
    private fun ensureReceiver(ctx:Context)=ModuleShortcutNotification.register(ctx,gPkg,
        { doToggle(ctx) },::openPanel,{ restartApp(ctx) })
    private fun doToggle(ctx: Context) {
        savePref("master_on", !gMasterOn,ctx)
        LogUtil.info("总开关 → $gMasterOn")
    }
    private fun restartApp(ctx: Context) { try { val i = ctx.packageManager.getLaunchIntentForPackage(gPkg); if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK); ctx.startActivity(i) }; mainHandler.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 1000) } catch (_: Exception) {} }

    private fun dp(ctx:Context,value:Float)=(value*ctx.resources.displayMetrics.density+0.5f).toInt()
    private val settingsEntry by lazy { HostSettingsEntryController(mainHandler,{gNames},{gPkg},
        {gMasterOn},{gVideoLongPressSettingsOn},{gCurrentActivity},::showPanel,legacyUi::collectAllWindows,legacyUi::collectUiTexts) }

    private fun targetCompatLabel(ctx: Context): String {
        if (gPkg != TargetNames.CN_PACKAGE) return ""
        val display = com.yagay.xhongguo.VerifiedVersionDisplay
        val version = runCatching {
            @Suppress("DEPRECATION")
            val pi = ctx.packageManager.getPackageInfo(gPkg, 0)
            val current = pi.versionName ?: gTargetVersionName
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
            gTargetVersionName = current
            gTargetVersionCode = code
            current
        }.getOrDefault(gTargetVersionName)
        return display.title + "：" + display.summary + "\n当前版本：" + version + " · " + display.state(version)
    }

    private fun showPanel(ctx:Context?) {
        val act=(ctx as? Activity) ?: gCurrentActivity ?: return
        val prefs=gPrefs ?: return
        HostSettingsPanel.show(act,prefs,{ targetCompatLabel(act) }) {
            applyMirroredSettings(act.applicationContext)
        }
    }
    private fun openPanel() { mainHandler.post { showPanel(gCurrentActivity) } }

    private fun handleTopZoneEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev == null) return false
        try {
            when (ev.actionMasked) { 0 -> { val y = ev.rawY; if (y in 0f..TOP_ZONE_HEIGHT.toFloat()) { gTopZoneTracking = true; gTopZoneStartY = y; gTopZoneActive = false } else { gTopZoneTracking = false; gTopZoneActive = false }; return false } }
            if (gTopZoneTracking) { if (!gTopZoneActive && ev.actionMasked == 2) { if (ev.rawY - gTopZoneStartY > 60) gTopZoneActive = true }; if (gTopZoneActive) { if (ev.actionMasked == 1 || ev.actionMasked == 3) { gTopZoneTracking = false; gTopZoneActive = false }; return true }; if (ev.actionMasked == 1 || ev.actionMasked == 3) gTopZoneTracking = false }
        } catch (_: Exception) {}
        return false
    }

    private fun pollUpdatePrompt(a: Activity, attempt: Int) {
        if (a.isFinishing || attempt > 10) return
        mainHandler.postDelayed({
            try {
                if (UpdateChecker.hasUpdate || UpdateChecker.lastError != null) {
                    UpdateChecker.showUpdateDialogIfNeeded(a)
                } else if (!a.isFinishing) {
                    pollUpdatePrompt(a, attempt + 1)
                }
            } catch (_: Exception) {}
        }, 1000)
    }

    fun showUpdateDialogIfAvailable() {
        val a = gCurrentActivity ?: return
        if (a.isFinishing) return
        mainHandler.post { UpdateChecker.showUpdateDialogIfNeeded(a) }
    }

    private fun detectTargetPackageVersion(pkg: String): Pair<String?, Long> {
        // onPackageReady may run BEFORE ActivityThread.currentApplication()
        // becomes non-null. Read using the system context if possible; otherwise
        // refresh the verified PackageInfo from Activity.onCreate.
        var ctx = appCtx
        if (ctx == null) {
            try {
                ctx = Class.forName("android.app.ActivityThread")
                    .getDeclaredMethod("currentApplication").invoke(null) as? Context
            } catch (_: Throwable) {}
        }
        if (ctx == null) {
            try {
                val at = Class.forName("android.app.ActivityThread")
                    .getDeclaredMethod("currentActivityThread").invoke(null)
                ctx = at?.javaClass?.getDeclaredMethod("getSystemContext")
                    ?.invoke(at) as? Context
            } catch (e: Throwable) {
                LogUtil.warn("目标版本早期获取系统 Context 失败: " +
                    e.javaClass.simpleName + ": " + e.message)
            }
        }
        if (ctx != null) {
            try {
                @Suppress("DEPRECATION")
                val pi = ctx.packageManager.getPackageInfo(pkg, 0)
                @Suppress("DEPRECATION")
                val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                    else pi.versionCode.toLong()
                LogUtil.info("目标版本通过 Context 识别: " + pi.versionName +
                    " versionCode=" + code)
                return pi.versionName to code
            } catch (e: Throwable) {
                LogUtil.warn("读取目标版本失败，稍后在 Activity 确认: " + e)
            }
        } else {
            LogUtil.warn("onPackageReady 时目标 Context 尚不可用，将在 Activity 启动后确认版本")
        }
        return null to -1L
    }

    private fun refreshTargetVersionFromActivity(activity: Activity) {
        if (gTargetVersionName != "未知" || activity.packageName != gPkg) return
        try {
            @Suppress("DEPRECATION")
            val pi = activity.packageManager.getPackageInfo(gPkg, 0)
            gTargetVersionName = pi.versionName ?: "未知"
            @Suppress("DEPRECATION")
            val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                else pi.versionCode.toLong()
            gTargetVersionCode = code
            LogUtil.info("Activity 验证目标版本=" + gTargetVersionName +
                " versionCode=" + gTargetVersionCode + " installedProfile=" +
                gNames.profileId)
            if (TargetNames.isUniversal(gNames)) {
                LogUtil.info("当前版本 " + gTargetVersionName +
                    " 使用独立通用 Hook；不加载任何历史版本混淆映射")
            }
        } catch (e: Throwable) {
            LogUtil.warn("Activity 验证目标版本失败: " + e.message)
        }
    }

    private val installedScopes = java.util.WeakHashMap<ClassLoader, MutableSet<String>>()
    private fun beforeHostEnter(a:Activity,created:Boolean) {
        if(created) {
            gCurrentActivity=a
            appCtx=a.applicationContext
            refreshTargetVersionFromActivity(a)
        } else systemBars.invalidateNavigation()
        initPrefs(a.applicationContext)
        appCtx=a.applicationContext
        ensureReceiver(a.applicationContext)
    }
    private fun applyHostBars(a:Activity) {
        if(gMasterOn && gStatusOn)applyCleanTop(a) else showStatusBar(a)
        if(gMasterOn && gNavBarOff)applyNavBar(a) else showNavBar(a)
    }
    private fun afterHostEnter(a:Activity,created:Boolean) {
        if(legacyUi.isShoppingMallDisabled() && a.javaClass.name==legacyUi.SHOP_ACTIVITY) {
            a.finish()
            if(created) { LogUtil.info("商城入口已禁用: "+a.javaClass.name);LogUtil.incr("shoppingActivityBlocked") }
        }
        applyHostBars(a)
        if(a.javaClass.name==legacyUi.MAIN_TAB_ACTIVITY)mainHandler.postDelayed({
            if(gCurrentActivity===a && !a.isDestroyed)legacyUi.scanShoppingTabIfNeeded(a,force=true)
        },if(created)200L else 0L)
        createNotification(a)
    }

    fun installBusinessHooks(module: MainHook, classLoader: ClassLoader, pkg: String) {
        val first = synchronized(installedScopes) {
            installedScopes.getOrPut(classLoader) { mutableSetOf() }.add(pkg)
        }
        if (!first) {
            LogUtil.info("Hook 生命周期: 已安装作用域，跳过重复注册 pkg=$pkg")
            return
        }
        LogUtil.info("── installBusinessHooks ── pkg=$pkg")
        InAppAudioBar.bottomBar = { activity -> legacyUi.findMallBottomBarRoot(activity) }
        InAppMiniPlayer.openHomeTab = { activity ->
            val tab = legacyUi.nativeTabClickForLabel(activity, "首页")
            if (tab != null) tab.performClick()
            else LogUtil.warn("应用内小窗：未找到首页导航点击控件")
        }
        legacyUi.resetResourceIds()
        gPkg = pkg
        systemBars.invalidateNavigation()

        try {
            val processCtx = try {
                Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").invoke(null) as? Context
            } catch (_: Throwable) {
                try { Class.forName("android.app.AppGlobals").getDeclaredMethod("getInitialApplication").invoke(null) as? Context } catch (_: Throwable) { null }
            }
            if (processCtx != null) {
                appCtx = processCtx.applicationContext
                initPrefs(processCtx.applicationContext)
            }
        } catch (e: Throwable) {
            LogUtil.warn("下载进程设置初始化失败，将使用磁盘直读兜底: ${e.javaClass.simpleName}: ${e.message}")
        }
        val detected = detectTargetPackageVersion(pkg)
        gTargetVersionName = detected.first ?: "未知"
        gTargetVersionCode = detected.second

        gNames = TargetNames.namesFor(pkg, detected.first, classLoader)
        appliedSettings=null
        reconciledSettings=null
        FeatureFaultGuard.reset()
        AudioFocusCoordinator.install(module)
        val runtimeCapabilities = RuntimeCapabilities.inspect(classLoader, pkg, detected.first)
        nativeContractObserved = runtimeCapabilities.any { it.name == "Native transport" && it.available }
        doubleTapBindingReady = false
        oledBindingReady = false
        maxQualityBindingCount = 0
        speedBindingReady = false
        swipeBindingReady = false
        longPressBindings = 0
        touchBindingReady = false
        resumeBindingReady = false
        // Re-read settings now the target version is known.
        appCtx?.let { initPrefs(it) }
        LogUtil.info("系统导航=" + (if (isGestureNavigation(appCtx)) "gesture" else "three-button/unknown") +
            " | verifiedUI=" + hasVerifiedUiProfile())
        if (TargetNames.isUniversal(gNames)) {
            LogUtil.info("通用 Hook 已启用：无旧版资源 ID、旧版混淆方法或版本猜测；" +
                "逐项按运行时接口安装，未发现则跳过")
        } else if (!hasVerifiedUiProfile()) {
            LogUtil.warn("精确版本映射未通过验证，禁用危险的旧版 UI 资源 Hook")
        }

        legacyUi.seedResourceIds()
        LogUtil.info("目标运行模式="+gNames.profileId+" | detectedVersion="+gTargetVersionName+"("+gTargetVersionCode+")")

        try {
            if (!UpdateChecker.checking && UpdateChecker.latestVersion == null) {
                LogUtil.info("作用域启动：自动触发更新检测")
                val ver = BuildConfig.VERSION_NAME.substringBefore(' ').substringBefore('(')
                UpdateChecker.checkUpdate(ver) { latest ->
                    if (latest != null) {
                        LogUtil.info("作用域启动发现新版本 $latest")
                        showUpdateDialogIfAvailable()
                    }
                }
            }
        } catch (e: Exception) { LogUtil.warn("作用域更新检测启动失败: $e") }

        val bindingAudit = HookBindingAudit()
        if(NativeFeatureInstaller.install(module,classLoader,pkg,detected.first,detected.second.toLong(),
                bindingAudit,{ gCurrentActivity },::publishNativeEngine,{ gVideoLongPressSettingsOn }) {
                val activity=gCurrentActivity
                if(activity!=null && !activity.isFinishing && !activity.isDestroyed)settingsEntry.openLongPressModuleSettings(activity)
            })longPressBindings++
        val registrar=NativeHookRegistrar(module,bindingAudit)
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?):Int =
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?) =
            registrar.constructors(clazz,hookId,block)

        legacyUi.installNavigation(module,classLoader,pkg,bindingAudit,registrar)

        // Consume the native double-tap callbacks before they dispatch a like,
        // animation or alternative double-tap action. No comment dependency,
        // global GestureDetector hook or time-window suppression of manual likes.
        val doubleTapCandidates=if(pkg==TargetNames.CN_PACKAGE)
            NativeDoubleTapContract.latest+NativeDoubleTapContract.older
        else gNames.doubleTapHandlers.map { NativeDoubleTapContract.Entry(it) }
        val installedDoubleTaps=mutableSetOf<java.lang.reflect.Method>()
        fun installDoubleTap(method:java.lang.reflect.Method):Boolean {
            if(method in installedDoubleTaps)return true
            val ok=bindingAudit.attempt("video-double-tap",method.toGenericString()) {
                module.hook(method).setId("disableVideoDoubleTap_"+installedDoubleTaps.size)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->
                        if(gMasterOn && gDisableDoubleTapOn) {
                            LogUtil.incr("videoDoubleTapConsumed");true
                        } else chain.proceed()
                    })
            }
            if(ok)installedDoubleTaps.add(method)
            return ok
        }
        for(entry in doubleTapCandidates.distinctBy { it.className }) {
            val method=if(pkg==TargetNames.CN_PACKAGE)
                NativeDoubleTapContract.resolveDiscovered(classLoader,entry.className)
            else NativeDoubleTapContract.resolve(classLoader,entry)
            method?.let(::installDoubleTap)
        }
        doubleTapBindingReady=installedDoubleTaps.isNotEmpty()
        LogUtil.info("视频双击 Hook: "+installedDoubleTaps.size+"/"+doubleTapCandidates.size+" 已注册；实际拦截待验证")
        // Always discover unknown gesture/popup owners from the actual APK;
        // known class names are a fast path, not an exhaustive version map.
        if(pkg==TargetNames.CN_PACKAGE) {
            DexContractDiscovery.arm(pkg,classLoader) { ctx,methods,popup,quality,controller,prepared,live,evidence->
                LiveFeedCleaner.installResolved(module,classLoader,bindingAudit,live) { adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.LIVE) }
                MediaMetadataRepository.installDiscoveredModelChange(module,classLoader,bindingAudit)
                if(quality!=null && NativePlaybackQuality.install(module,classLoader,bindingAudit,quality) && controller!=null) {
                    NativePlaybackQuality.installPrepared(module,classLoader,bindingAudit,prepared)
                    NativePlaybackQuality.installController(module,classLoader,bindingAudit,controller,quality)
                }
                if(popup!=null)DanmakuMenuCleaner.installResolved(module,classLoader,popup,bindingAudit)
                methods.forEach(::installDoubleTap)
                doubleTapBindingReady=installedDoubleTaps.isNotEmpty()

                com.yagay.xhongguo.FeatureAvailabilityRegistry.updateLocal(ctx,"double_tap_comment",
                    com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence(
                        if(doubleTapBindingReady)com.yagay.xhongguo.FeatureAvailabilityPolicy.State.PARTIAL
                        else com.yagay.xhongguo.FeatureAvailabilityPolicy.State.UNKNOWN,
                        evidence+"；已注册="+installedDoubleTaps.size+"，实际效果待验证"))
            }
        }

        // Install the SDK fallback immediately. A DEX-verified native
        // prepare scope suppresses this fallback only for its own engine/model.
        maxQualityBindingCount=NativePlaybackQuality.installModelBinding(module,classLoader,bindingAudit)
        if(pkg==TargetNames.CN_PACKAGE && NativeRuntimeProfile.modern(classLoader))
            NativePlaybackQuality.install(module,classLoader,bindingAudit,
                DexSignatureIndex.QualitySelector("i15.q\$a","a","c"))
        if (!NativePlaybackQuality.installed() && gNames.resolutionController.isNotBlank()) {
            try {
                val controllerClass = Class.forName(gNames.resolutionController, false, classLoader)
                val engineField = controllerClass.getDeclaredField(gNames.resolutionEngineField).apply { isAccessible = true }
                for ((methodIndex, methodName) in gNames.resolutionModelMethods.withIndex()) {
                    ham(controllerClass, methodName, "maxQualityModel_${methodIndex}") { chain ->
                        val controller = chain.thisObject
                        val model = try { chain.getArg(0) } catch (_: Throwable) { null }
                        val highest = legacyQuality.findHighestResolution(model)

                        if (gNames.resolutionApplyMethod.isBlank()) {

                            try {
                                val engineBefore = if (controller != null) engineField.get(controller) else null
                                if (engineBefore != null && highest != null) legacyQuality.engineResolutions[engineBefore] = highest
                            } catch (_: Throwable) {}
                        } else if (controller != null && highest != null) {
                            legacyQuality.controllerResolutions[controller] = highest
                        }

                        val result = chain.proceed()
                        try {
                            if (highest != null) {
                                LogUtil.info("最高画质：检测到 $highest rank=${legacyQuality.resolutionRank(highest)}")
                                if (gNames.resolutionApplyMethod.isNotBlank()) {

                                    if (gMasterOn && gMaxQualityOn) legacyQuality.applyHighestViaController(controller, highest)
                                } else {
                                    val engine = if (controller != null) engineField.get(controller) else null
                                    legacyQuality.rememberAndApplyHighestResolution(engine, model)
                                }
                            }
                        } catch (e: Throwable) {
                            LogUtil.warn("最高画质：应用失败: $e")
                        }
                        result
                    }
                }

                if (gNames.resolutionApplyMethod.isBlank()) {
                    val engineClass = Class.forName("com.ss.ttvideoengine.TTVideoEngine", false, classLoader)
                    ham(engineClass, "configResolution", "maxQualityConfig") { chain ->
                        if (!gMasterOn || !gMaxQualityOn) return@ham chain.proceed()
                        val engine = chain.thisObject
                        val highest = try { legacyQuality.engineResolutions[engine] } catch (_: Throwable) { null }
                        if (highest == null) return@ham chain.proceed()
                        try {
                            val requested = chain.getArg(0)
                            if (requested !== highest) {
                                val args = chain.args.toTypedArray()
                                args[0] = highest
                                LogUtil.info("最高画质：拦截 $requested -> $highest")
                                LogUtil.incr("maxQualityOverride")
                                return@ham chain.proceed(args)
                            }
                        } catch (_: Throwable) {}
                        chain.proceed()
                    }
                    LogUtil.info("  ✓ 默认最高画质 ${gNames.resolutionController} + TTVideoEngine")
                } else {
                    LogUtil.info("  ✓ 默认最高画质 ${gNames.resolutionController}.${gNames.resolutionApplyMethod}（原生切画质链）")
                }
            } catch (e: Throwable) {
                LogUtil.warn("  默认最高画质 Hook 失败: $e")
            }
        }

        longPressBindings+=HostPopupHooks.install(module,classLoader,registrar,settingsEntry,legacyUi::requestMineWindowScan)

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
                            if (gMasterOn && gStatusOn) applyCleanTop(a) else showStatusBar(a)
                            if (gMasterOn && gNavBarOff) applyNavBar(a) else showNavBar(a)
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
                gNames.seriesFragmentRefreshMethod,
            )) {
                ham(c, methodName, "seriesFragment_$methodName") { chain ->
                    val result = chain.proceed()
                    legacyUi.registerShortSeriesFragment(chain.thisObject)
                    legacyUi.reapplySeriesPageState(
                        chain.thisObject,
                        "$className#$methodName",
                        refreshLayout = methodName != gNames.seriesFragmentRefreshMethod,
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
                    mainHandler.post { applyCleanTop(a) }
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

        if (TargetNames.isUniversal(gNames)) {
            // PlaybackParams is a stable, inspectable SDK type in 7.3.5.32.
            // Observe changes rather than guessing percentage-player classes.
            try {
                val paramsClass = Class.forName(
                    "com.ss.ttm.player.PlaybackParams", false, classLoader)
                module.hook(paramsClass.getDeclaredMethod(
                    "setSpeed", java.lang.Float.TYPE))
                    .setId("universalPlaybackParamsSpeed")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (!defaultSpeedEnabledNow()) return@Hooker chain.proceed()
                        val requested = chain.getArg(0) as? Float
                        if (requested == null ||
                            kotlin.math.abs(requested - gDefaultSpeed) < 0.001f)
                            chain.proceed()
                        else {
                            val args = chain.args.toTypedArray()
                            args[0] = gDefaultSpeed
                            LogUtil.incr("defaultSpeedUniversalForce")
                            chain.proceed(args)
                        }
                    })
                speedBindingReady = true
                LogUtil.info("  ✓ 通用默认倍速 PlaybackParams.setSpeed(float)" +
                    " + VideoContext.setPlayBackParams")
            } catch (e: Throwable) {
                LogUtil.warn("  通用默认倍速 Hook 无法绑定: " + e.javaClass.simpleName)
            }
        } else try {
            val isNewCn = gNames.profileId == "CN-7.3.3.18"
            val isOversea = gNames.profileId == "OVERSEA-7.3.1.32"

            val percentPlayerClassName = when {
                isNewCn -> "nx4.w"
                isOversea -> "ys4.x"
                else -> "ov4.x"
            }
            val controllerClassName = when {
                isNewCn -> "com.dragon.read.component.shortvideo.impl.v2.view.adapter.a"
                isOversea -> "lt4.v"
                else -> "bw4.v"
            }
            val controllerSetMethod = when {
                isNewCn -> "v2"
                isOversea -> "u2"
                else -> "r2"
            }
            val controllerCacheMethod = if (isNewCn) "w" else "getCacheVideoSpeed"

            val playerClass = Class.forName(percentPlayerClassName, false, classLoader)
            hac(playerClass, "defaultSpeedPlayerCtor") { chain ->
                val result = chain.proceed()
                try {
                    speedController.onCreated(chain.thisObject,true)
                } catch (_: Throwable) {}
                result
            }
            val setPlaySpeed = playerClass.getDeclaredMethod("setPlaySpeed", Integer.TYPE)
            module.hook(setPlaySpeed).setId("defaultSpeedPercentPlayer")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    try { speedController.register(chain.thisObject,true) } catch (_: Throwable) {}
                    if (!defaultSpeedEnabledNow()) return@Hooker chain.proceed()
                    val wanted = defaultSpeedPercent()
                    val requested = try { chain.getArg(0) as? Int } catch (_: Throwable) { null }
                    if (requested == wanted) return@Hooker chain.proceed()
                    val args = chain.args.toTypedArray()
                    args[0] = wanted
                    LogUtil.incr("defaultSpeedPercentForce")
                    chain.proceed(args)
                })

            val controllerClass = Class.forName(controllerClassName, false, classLoader)
            val controllerSetter = controllerClass.getDeclaredMethod(
                controllerSetMethod,
                Boolean::class.javaPrimitiveType,
                java.lang.Float.TYPE,
                Boolean::class.javaPrimitiveType,
            )
            module.hook(controllerSetter).setId("defaultSpeedControllerSet")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    if (!defaultSpeedEnabledNow()) return@Hooker chain.proceed()
                    val args = chain.args.toTypedArray()
                    args[1] = gDefaultSpeed
                    LogUtil.incr("defaultSpeedControllerForce")
                    chain.proceed(args)
                })
            val cacheGetter = controllerClass.getDeclaredMethod(controllerCacheMethod, String::class.java)
            module.hook(cacheGetter).setId("defaultSpeedCacheGetter")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    if (defaultSpeedEnabledNow()) gDefaultSpeed else chain.proceed()
                })
            val currentGetter = controllerClass.getDeclaredMethod("getCurrentPlaySpeed")
            module.hook(currentGetter).setId("defaultSpeedCurrentGetter")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    if (defaultSpeedEnabledNow()) defaultSpeedPercent() else chain.proceed()
                })

            val autoplayClass = Class.forName("com.dragon.read.component.shortvideo.impl.autoplay.o", false, classLoader)
            hac(autoplayClass, "defaultSpeedAutoplayCtor") { chain ->
                val result = chain.proceed()
                try {
                    speedController.onCreated(chain.thisObject,false)
                } catch (_: Throwable) {}
                result
            }
            val autoSetSpeed = autoplayClass.getDeclaredMethod("setSpeed", java.lang.Float.TYPE)
            module.hook(autoSetSpeed).setId("defaultSpeedFloatPlayer")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    try { speedController.register(chain.thisObject,false) } catch (_: Throwable) {}
                    if (!defaultSpeedEnabledNow()) return@Hooker chain.proceed()
                    val requested = try { chain.getArg(0) as? Float } catch (_: Throwable) { null }
                    if (requested != null && kotlin.math.abs(requested - gDefaultSpeed) < 0.001f) return@Hooker chain.proceed()
                    val args = chain.args.toTypedArray()
                    args[0] = gDefaultSpeed
                    LogUtil.incr("defaultSpeedFloatForce")
                    chain.proceed(args)
                })

            LogUtil.info("  ✓ 默认倍速 | profile=${gNames.profileId} | player=$percentPlayerClassName.setPlaySpeed | controller=$controllerClassName.$controllerSetMethod/$controllerCacheMethod | autoplay=setSpeed")
        } catch (e: Throwable) {
            LogUtil.warn("  默认倍速 Hook 失败 | profile=${gNames.profileId}: $e")
        }

        fun hookPlaybackState(className: String, hookId: String) {
            if (className.isBlank()) return
            try {
                val c = Class.forName(className, false, classLoader)
                val count = ham(c, "onPlaybackStateChanged", hookId) { chain ->
                    val result = chain.proceed()
                    try {
                        val state = if (className == "com.ss.android.videoshop.controller.VideoController") {
                            val engine = chain.getArg(0)
                            val current = NativeMetadataAccess.call(chain.thisObject, "getVideoEngine")
                            if (engine == null || current !== engine) return@ham result
                            val nativeState = chain.getArg(1) as? Int
                            nativeState
                        } else chain.args.lastOrNull { it is Int } as? Int
                        when (state) {
                            1 -> {
                                if (className == "com.ss.android.videoshop.controller.VideoController") {
                                    SystemMediaBridge.rememberController(chain.thisObject)
                                }
                                SystemMediaBridge.onNativePlayback(true, "$className#state=1",
                                    chain.thisObject)
                                legacyUi.setVideoPaused(false, "$className#state=1")
                                scheduleDefaultSpeedApply("$className#state=1")
                            }
                            2 -> {
                                SystemMediaBridge.onNativePlayback(false,
                                    "$className#state=2", chain.thisObject)
                                legacyUi.setVideoPaused(true, "$className#state=2")
                            }
                            0, 3 -> if (legacyUi.gVideoPaused) legacyUi.refreshVideoPauseState("$className#state=$state", false)
                        }
                    } catch (e: Throwable) { LogUtil.warn("playback state parse failed: $className: $e") }
                    result
                }
                LogUtil.info("  playback detector: $className installed=$count")
            } catch (e: Throwable) { LogUtil.warn("  playback detector missing: $className: $e") }
        }

        // The universal controller is installed only by NativePlaybackHooks.
        // Legacy detectors remain confined to a verified legacy profile.
        if(!TargetNames.isUniversal(gNames)) {
            hookPlaybackState(NativeHookContract.CONTROLLER,"vcState")
            hookPlaybackState(gNames.playbackState,"nsState")
        }

        // 7.3.5.32 APK confirms these stable VideoShop APIs. The older
        // obfuscated shortHolder (7.3.3.18) no longer exists, so callback
        // observation must not rely on gNames.shortHolder or legacyUi.gVideoPaused.
        try {
            val videoContextClass = Class.forName(
                "com.ss.android.videoshop.context.VideoContext", false, classLoader
            )
            var mediaHookCount = 0
            for ((methodIndex, method) in NativeHookContract.methods(videoContextClass, NativeHookContract.contextEvents)
                .withIndex()) {
                try {
                    module.hook(method)
                        .setId("xhNativeVideoContext_${method.name}_$methodIndex")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            val result = chain.proceed()
                            try {
                                val action = method.name
                                when (action) {
                                    "onVideoPlay", "onEnginePlayStart", "onFirstPlayStart" -> {
                                        SystemMediaBridge.onNativeVideoEvent(
                                            chain.thisObject, "VideoContext#$action", true)
                                        SystemMediaBridge.onNativeVideoStart(
                                            chain.thisObject, "VideoContext#$action")
                                        if(!TargetNames.isUniversal(gNames))legacyUi.setVideoPaused(false,"VideoContext#$action")
                                    }
                                    "onVideoPause", "onVideoReleased" -> {
                                        SystemMediaBridge.onNativeVideoEvent(
                                            chain.thisObject, "VideoContext#$action", false)
                                        if(!TargetNames.isUniversal(gNames))legacyUi.setVideoPaused(true,"VideoContext#$action")
                                    }
                                }
                            } catch (e: Throwable) {
                                LogUtil.warn("系统媒体: VideoContext 事件异常: " + e.message)
                            }
                            result
                        })
                    mediaHookCount++
                } catch (e: Throwable) {
                    LogUtil.warn("系统媒体: VideoContext 回调 Hook 失败 "+
                        method.name + ": " + e.message)
                }
            }
            for (name in listOf("onLifeCycleOnPause", "onLifeCycleOnStop")) {
                videoContextClass.declaredMethods.filter { it.name == name &&
                    HookBindingAudit.instanceVoid(it, "androidx.lifecycle.LifecycleOwner") }
                    .forEachIndexed { index, method ->
                        try {
                            module.hook(method)
                                .setId("xhNativeVideoLifecycle_${name}_$index")
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(Hooker { chain ->
                                    LogUtil.info("系统媒体: VideoContext.$name before" +
                                        " isEnabled=" + SystemMediaBridge.enabled)
                                    val result = chain.proceed()
                                    LogUtil.info("系统媒体: VideoContext.$name after")
                                    result
                                })
                        } catch (e: Throwable) {
                            LogUtil.warn("系统媒体: VideoContext lifecycle Hook " +
                                name + " failed: " + e.message)
                        }
                    }
            }
            for ((i, method) in NativeHookContract.methods(videoContextClass, NativeHookContract.contextTransport).withIndex()) {
                module.hook(method)
                    .setId("xhNativeVideoTransport_$i")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (method.name == "pause" && PlaybackCoordinator.protectPause(
                                chain.thisObject, PlaybackCoordinator.PauseLayer.VIDEO_CONTEXT)) {
                            return@Hooker null
                        }
                        val result = chain.proceed()
                        if (method.name == "play") {
                            SystemMediaBridge.onNativeVideoStart(chain.thisObject, "VideoContext#play")
                        } else {
                            SystemMediaBridge.onNativeVideoEvent(
                                chain.thisObject, "VideoContext#pause", false)
                        }
                        result
                    })
                mediaHookCount++
            }
            LogUtil.info("  ✓ system media native VideoContext hooks: $mediaHookCount")
        } catch (e: Throwable) {
            LogUtil.warn("  system media VideoContext hooks missing: " + e)
        }

        // Native transport and actual state confirmation are bound through
        // the audited SDK signatures, independently of obfuscated holders.
        PlaybackTransport.configureAuthority(TargetNames.isUniversal(gNames))
        NativePlaybackHooks.install(module,classLoader,TargetNames.isUniversal(gNames),
            { gCurrentActivity },::publishNativeEngine,::observeNativeEngine,bindingAudit)

        NativeMetadataHooks.installSeries(module,classLoader,bindingAudit) { gMasterOn && (gSystemMediaOn || PlaybackRuntimeConfig.current().continuity || SeriesEpisodeLabel.active()) }

        // Passive lifecycle registration supplements the manager tree.
        try {
            val fragment = Class.forName(
                "com.dragon.read.component.shortvideo.impl.v2.ShortSeriesSingleFragment",
                false, classLoader)
            var count = 0
            for ((i, method) in fragment.declaredMethods.filter {
                it.parameterCount == 0 && it.name in setOf("onResume",
                    "onVisible", "onDataRefreshed", "onDestroyView")
            }.withIndex()) {
                module.hook(method).setId("xhMetadataLifecycle_$i")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val result = chain.proceed()
                        if (method.name == "onDestroyView")
                            NativeMetadataAccess.forgetFragment(chain.thisObject)
                        else if (gMasterOn && gSystemMediaOn) {
                            NativeMetadataAccess.observeFragment(chain.thisObject)
                            SystemMediaBridge.onNativeSeriesMetadataAvailable()
                        }
                        result
                    })
                count++
            }
            LogUtil.info("系统媒体: 通用 Fragment 生命周期 hooks=$count")
        } catch (e: Throwable) {
            LogUtil.info("系统媒体: Fragment lifecycle unavailable=" + e.javaClass.simpleName)
        }

        NativeMetadataHooks.installEntity(module,classLoader,bindingAudit)

        try {
            val controller = Class.forName(
                "com.ss.android.videoshop.controller.VideoController", false, classLoader
            )
            for ((i, method) in NativeHookContract.methods(controller, listOf(NativeHookContract.sig("play", "void"))).withIndex()) {
                module.hook(method)
                    .setId("xhSystemMediaControllerPlay_$i")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val result = chain.proceed()
                        SystemMediaBridge.onNativeVideoStart(
                            chain.thisObject, "VideoController#play")
                        result
                    })
            }
            LogUtil.info("  ✓ system media native VideoController.play observer")
        } catch (e: Throwable) {
            LogUtil.warn("  system media VideoController.play observer unavailable: " + e.message)
        }

        try {
            val controller = Class.forName("com.ss.android.videoshop.controller.VideoController", false, classLoader)
            val pausingMethods = NativeHookContract.methods(controller,
                listOf(NativeHookContract.sig("pause", "void"), NativeHookContract.sig("pauseVideo", "void")))
            for ((index, method) in pausingMethods.withIndex()) {
                module.hook(method).setId("miniHoldPause_" + index)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (PlaybackCoordinator.protectPause(chain.thisObject,
                                PlaybackCoordinator.PauseLayer.CONTROLLER)) {
                            null
                        } else {
                            val result = chain.proceed()
                            SystemMediaBridge.onNativeVideoEvent(
                                chain.thisObject, "VideoController#pause", false)
                            result
                        }
                    })
            }
            LogUtil.info("  ✓ mini player native pause guards: " + pausingMethods.size)
        } catch (e: Throwable) {
            LogUtil.warn("  mini player pause guard unavailable: " + e.message)
        }

        legacyUi.installNativePlayerUi(module,classLoader,registrar,::scheduleDefaultSpeedApply)

        try {
            val mgrClass = Class.forName("com.dragon.read.base.ssconfig.SsConfigMgr", false, classLoader)
            ham(mgrClass, "getABValueJson", "downloadLimitAB") { chain ->
                try {
                    val key = chain.getArg(0)?.toString()
                    if (key == DOWNLOAD_LIMIT_AB_KEY && downloadUnlimitEnabledNow()) {
                        val json = customDownloadLimitJson()
                        LogUtil.incr("downloadLimitABOverride")
                        LogUtil.info("download limit override: SsConfigMgr.getABValueJson -> $json profile=${gNames.profileId}")
                        return@ham json
                    }
                } catch (e: Throwable) {
                    LogUtil.warn("download limit AB override failed: ${e.javaClass.simpleName}: ${e.message}")
                }
                chain.proceed()
            }
            LogUtil.info("  ✓ 下载数量限制 AB Hook SsConfigMgr.getABValueJson")
        } catch (e: Throwable) {
            LogUtil.warn("  下载数量限制 AB Hook 失败: $e")
        }

        if (!TargetNames.isUniversal(gNames)) try {
            val svcClass = Class.forName("s93.q", false, classLoader)
            val a7Methods = svcClass.declaredMethods.filter { it.name == "A7" && it.parameterCount >= 1 }
            a7Methods.forEachIndexed { index, method ->
                module.hook(method).setId("downloadLimitKmpA7_$index")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val key = try { chain.getArg(0)?.toString() } catch (_: Throwable) { null }
                        if (key == DOWNLOAD_LIMIT_AB_KEY && downloadUnlimitEnabledNow()) {
                            val json = customDownloadLimitJson()
                            LogUtil.incr("downloadLimitKmpOverride")
                            LogUtil.info("download limit override: s93.q.A7 -> $json profile=${gNames.profileId}")
                            json
                        } else chain.proceed()
                    })
            }
            if (a7Methods.isNotEmpty()) LogUtil.info("  ✓ 下载数量限制 KMP Hook s93.q.A7")
        } catch (_: Throwable) {}

        if (!TargetNames.isUniversal(gNames)) try {
            val configClass = Class.forName("xh5.f", false, classLoader)
            hac(configClass, "downloadLimitConfigCtor") { chain ->
                val result = chain.proceed()
                if (downloadUnlimitEnabledNow() && overwriteDownloadLimitObject(chain.thisObject)) {
                    LogUtil.incr("downloadLimitObjectOverride")
                    LogUtil.info("download limit override: xh5.f ctor a/b/c=${currentDownloadLimitValues()}")
                }
                result
            }
            try {
                val serializerClass = Class.forName("xh5.f\$a", false, classLoader)
                ham(serializerClass, "deserialize", "downloadLimitDeserialize") { chain ->
                    val result = chain.proceed()
                    if (downloadUnlimitEnabledNow() && overwriteDownloadLimitObject(result)) {
                        LogUtil.incr("downloadLimitDeserializeOverride")
                        LogUtil.info("download limit override: xh5.f\$a.deserialize a/b/c=${currentDownloadLimitValues()}")
                    }
                    result
                }
            } catch (_: Throwable) {}
            LogUtil.info("  ✓ 下载数量限制对象 Hook xh5.f")
        } catch (_: Throwable) {}

        try { val c = Class.forName("com.dragon.read.component.biz.impl.BsGoldBoxServiceImpl", false, classLoader); ham(c, "tryAttach", "gb") { chain -> if (adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.COIN)) { AdRuntimeEvidence.record("adGoldBoxBlocked"); null } else chain.proceed() }; LogUtil.info("  ✓ goldBox") } catch (e: Exception) { LogUtil.warn("  BsGoldBoxServiceImpl 未找到") }
        try { val c = Class.forName("com.bytedance.ug.sdk.novel.pendant.PlanPendantServiceImpl", false, classLoader); ham(c, "triggerEvent", "pd") { chain -> if (adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.PENDANT)) { AdRuntimeEvidence.record("adPendantBlocked"); null } else chain.proceed() }; LogUtil.info("  ✓ pendant") } catch (e: Exception) { LogUtil.warn("  PlanPendantServiceImpl 未找到") }

        try { var rc: Class<*>? = null; try { rc = Class.forName("com.dragon.read.component.biz.impl.bookmall.holder.video.VideoRedPacketHolder", false, classLoader) } catch (_: Exception) {}; if (rc != null) { hac(rc, "rp") { chain -> if (!adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.RED_PACKET)) chain.proceed() else { val r = chain.proceed(); try { val iv = chain.thisObject.javaClass.getField("itemView").get(chain.thisObject) as? View; if (iv?.visibility == View.VISIBLE) AdRuntimeEvidence.record("adRedPacketHidden"); iv?.visibility = View.GONE; iv?.layoutParams = ViewGroup.LayoutParams(0, 0) } catch (_: Exception) {}; r } }; LogUtil.info("  ✓ redPack") } } catch (e: Exception) { LogUtil.warn("redPack: $e") }

        legacyUi.installViewHooks(module,classLoader,bindingAudit,registrar)

        // Prefer the already registered native OnScrollListener implementation.
        // Fall back to independent verified RecyclerView state entry points.
        // Never subclass a host class from the module's own ClassLoader.
        NativePagerScrollObserver.install(module,classLoader,bindingAudit,
            { if(gMasterOn)gCurrentActivity else null })
        if(pkg==TargetNames.CN_PACKAGE)
            NativeSwipePerformanceController.install(module,classLoader,bindingAudit,
                { if(gMasterOn)gCurrentActivity else null })
        try { val c = Class.forName("androidx.swiperefreshlayout.widget.SwipeRefreshLayout", false, classLoader); module.hook(c.getDeclaredMethod("onInterceptTouchEvent", android.view.MotionEvent::class.java)).setId("sw").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (gMasterOn && gRefreshOff) false else chain.proceed() }); swipeBindingReady = true; LogUtil.info("  ✓ swipe") } catch (e: Exception) { LogUtil.warn("  SwipeRefreshLayout 未找到") }

        if (gNames.topZoneTouch.isNotBlank()) try { val c = Class.forName(gNames.topZoneTouch, false, classLoader); module.hook(c.getDeclaredMethod("onTouchEvent", android.view.MotionEvent::class.java)).setId("tz1").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (gMasterOn && gTopZoneOn && handleTopZoneEvent(chain.getArg(0) as? android.view.MotionEvent)) true else chain.proceed() }); LogUtil.info("  ✓ ${gNames.topZoneTouch}") } catch (e: Exception) { LogUtil.warn("  ${gNames.topZoneTouch} 未找到") }
        try {
            val c = Class.forName("android.app.Activity", false, classLoader)
            module.hook(c.getDeclaredMethod("dispatchTouchEvent", android.view.MotionEvent::class.java))
                .setId("tz2")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val ev = chain.getArg(0) as? android.view.MotionEvent
                    val activity = chain.thisObject as? Activity
                    if(gMasterOn)UiWorkBudget.touch(activity,ev)
                    try { legacyUi.observeNativeTabTouch(ev, activity) } catch (e: Throwable) {
                        LogUtil.warn("应用内小窗触摸导航检测失败: " + e.message)
                    }
                    PlayerTimelineOverlay.observeTouch(activity,ev)
                    try { settingsEntry.observeVideoLongPress(ev, activity) } catch (_: Throwable) {}
                    if (gMasterOn && gTopZoneOn && handleTopZoneEvent(ev)) true
                    else chain.proceed()
                })
            touchBindingReady = true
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
                            val activity = chain.thisObject as? Activity
                            try {
                                val event = chain.getArg(0) as? android.view.MotionEvent
                                if(gMasterOn)UiWorkBudget.touch(activity,event)
                                PlayerTimelineOverlay.observeTouch(activity,event)
                                settingsEntry.observeVideoLongPress(event, activity)
                            } catch (e: Throwable) {
                                LogUtil.warn("全集长按触摸观察异常: " + e.message)
                            }
                            chain.proceed()
                        })
                    LogUtil.info("  ✓ fullscreen touch " + method.declaringClass.name)
                } catch (e: Throwable) {
                    LogUtil.warn("  fullscreen touch hook failed: " + e.message)
                }
            }
        } catch (e: Throwable) {
            LogUtil.warn("全集长按监听初始化失败: " + e.message)
        }

        resumeBindingReady=HostActivityHooks.install(module,classLoader,registrar,mainHandler,settingsEntry,
            {gCurrentActivity},{gCurrentActivity=it},::beforeHostEnter,::afterHostEnter,
            { a->pollUpdatePrompt(a,0) },legacyUi::startPeriodicScan,legacyUi::stopPeriodicScan,
            { reason->legacyUi.refreshVideoPauseState(reason) },
            { a->legacyUi.requestFullScan();applyHostBars(a) },
            { intent->legacyUi.isShoppingMallDisabled() && legacyUi.isShoppingActivityIntent(intent) })

        settingsEntry.install(module,classLoader) { checked->savePref("master_on",checked) }

        if (gNames.oledBright.isNotBlank() &&
            gNames.oledBrightAction.isNotBlank()) try {
            val hClass = Class.forName(gNames.oledBright, false, classLoader)
            val brightActionClass = Class.forName(gNames.oledBrightAction, false, classLoader)
            module.hook(hClass.getDeclaredMethod("a", java.util.List::class.java)).setId("oled").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                if (!gMasterOn || !gOledProtectOn) return@Hooker chain.proceed()
                try {
                    val list = chain.getArg(0) as? java.util.List<*>
                    if (list != null && list.isNotEmpty()) {
                        val filtered = list.filter { it == null || !brightActionClass.isInstance(it) }
                        if (filtered.size < list.size) {
                            LogUtil.incr("oledBrightBlock")
                            val na = chain.args.toTypedArray()
                            na[0] = java.util.ArrayList(filtered)
                            return@Hooker chain.proceed(na)
                        }
                    }
                } catch (_: Exception) {}
                chain.proceed()
            })
            oledBindingReady = true
            LogUtil.info("  ✓ OLED 亮度拦截（默认关闭）")
        } catch (e: Exception) { LogUtil.warn("  ${gNames.oledBright} OLED 未找到: $e") }

        if (gNames.pauseAdEntryClass.isNotBlank() &&
            gNames.pauseAdEntryMethod.isNotBlank()) try {
            val c = Class.forName(gNames.pauseAdEntryClass, false, classLoader)
            ham(c, gNames.pauseAdEntryMethod, "pauseAdEntry") { chain -> if (adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.PAUSE)) { AdRuntimeEvidence.record("adLegacyPauseBlocked"); null } else chain.proceed() }
            LogUtil.info("  ✓ 暂停广告入口 ${gNames.pauseAdEntryClass}.${gNames.pauseAdEntryMethod}")
        } catch (e: Exception) {
            LogUtil.warn("  暂停广告入口 ${gNames.pauseAdEntryClass}.${gNames.pauseAdEntryMethod} 未找到: $e")
        }

        NativeAdCleaner.install(module,classLoader,bindingAudit,pkg==TargetNames.CN_PACKAGE,pkg==TargetNames.CN_PACKAGE && detected.first=="7.4.2.32") { category -> adEnabled(category) }
        LegacyAdCompatibility.install(module, classLoader, bindingAudit, gNames, ::adEnabled)
        if (pkg == TargetNames.CN_PACKAGE && detected.first == "7.4.2.32")
            LiveFeedCleaner.install(module, classLoader, bindingAudit) { adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.LIVE) }

        // Restore original main opt-in behavior without adding new host mappings.
        try { val c = Class.forName("com.dragon.read.component.biz.impl.privilege.PrivilegeManager", false, classLoader)
            ham(c, "isVip", "vipIsVip") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "isAnyVip", "vipAny") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "canReadShortStory", "vipRead") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "hasVipShortSeriesPrivilege", "vipSeries") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "b", "vipSubType") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "hasNoAdFollAllScene", "vipNoAd") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "hasNoAdForShortSeries", "vipNoAdS") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }

            try {
                val vim = Class.forName("com.dragon.read.user.model.VipInfoModel", false, classLoader)
                val vct = Class.forName("com.dragon.read.rpc.model.VipCommonSubType", false, classLoader)
                val vc = vim.getDeclaredConstructor(String::class.java, String::class.java, String::class.java, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, vct)
                vc.isAccessible = true
                val de = vct.getEnumConstants()[0]
                val fakeModel = { vc.newInstance("2099-12-31 23:59:59", "1", "99999999", true, false, 0, true, de) }
                c.declaredMethods.filter { it.name == "getVipInfo" }.forEachIndexed { i, m -> try { module.hook(m).setId("vipGetInfo_$i").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (gMasterOn && gVipOn) fakeModel() else chain.proceed() }) } catch (_: Exception) {} }
                module.hook(c.getDeclaredMethod("getAllVipInfo")).setId("vipGetAll").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (gMasterOn && gVipOn) java.util.Collections.singletonList(fakeModel()) else chain.proceed() })
                LogUtil.info("  ✓ getVipInfo 模型")
            } catch (e2: Exception) { LogUtil.warn("  getVipInfo 模型 hook 失败: $e2") }
            LogUtil.info("  ✓ VIP 解锁 (PrivilegeManager)") } catch (e: Exception) { LogUtil.warn("  PrivilegeManager 未找到: $e") }
        try { val c = Class.forName("com.dragon.read.component.NsUserInfoDependImpl", false, classLoader)
            ham(c, "isVip", "nsVip") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            try {
                val vim = Class.forName("com.dragon.read.user.model.VipInfoModel", false, classLoader)
                val vct = Class.forName("com.dragon.read.rpc.model.VipCommonSubType", false, classLoader)
                val vc = vim.getDeclaredConstructor(String::class.java, String::class.java, String::class.java, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, vct)
                vc.isAccessible = true
                val de = vct.getEnumConstants()[0]
                module.hook(c.getDeclaredMethod("getVipInfoModel")).setId("vipGetModel").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain -> if (gMasterOn && gVipOn) vc.newInstance("2099-12-31 23:59:59", "1", "99999999", true, false, 0, true, de) else chain.proceed() })
                LogUtil.info("  ✓ getVipInfoModel")
            } catch (e2: Exception) { LogUtil.warn("  getVipInfoModel hook 失败: $e2") }
            LogUtil.info("  ✓ NsUserInfoDependImpl.isVip") } catch (e: Exception) { LogUtil.warn("  NsUserInfoDependImpl 未找到: $e") }
        try { val c = Class.forName("com.dragon.read.component.NsComicAdDependImpl", false, classLoader)
            ham(c, "isVipUser", "comicVip") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            LogUtil.info("  ✓ NsComicAdDependImpl.isVipUser") } catch (e: Exception) { LogUtil.warn("  NsComicAdDependImpl 未找到: $e") }

        if (gNames.kmpVipModel.isNotBlank() &&
            gNames.kmpAcctService.isNotEmpty()) try {
            val eCls = Class.forName(gNames.kmpVipModel, false, classLoader)
            val eCtor = eCls.getDeclaredConstructor(String::class.java, String::class.java, String::class.java, java.lang.Boolean::class.java, java.lang.Boolean::class.java, Integer::class.java, java.lang.Boolean::class.java, Integer::class.java, java.lang.Boolean::class.java, Integer::class.java, java.lang.Boolean::class.java)
            eCtor.isAccessible = true
            var kmpHooked = 0
            for (svc in gNames.kmpAcctService) {
                try {
                    val c = Class.forName(svc, false, classLoader)
                    module.hook(c.getDeclaredMethod("getVipInfo")).setId("kmpVipInfo_$svc").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                        if (gMasterOn && gVipOn) { try { eCtor.newInstance("1", "2099-12-31 23:59:59", "99999999", true, true, 0, true, 0, true, 0, true) } catch (_: Exception) { chain.proceed() } } else chain.proceed()
                    })
                    kmpHooked++
                } catch (_: Exception) {}
            }
            LogUtil.info("  ✓ KMP getVipInfo hooked=$kmpHooked ($gNames.kmpVipModel)") } catch (e: Exception) { LogUtil.warn("  KMP vip 模型 ${gNames.kmpVipModel} 未找到: $e") }
        try { val c = Class.forName("com.dragon.read.component.biz.impl.NsVipImpl", false, classLoader)
            ham(c, "isVip", "nvVip") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "isSpecificVipOrHigher", "nvSpec") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "canShowVipCenter", "nvCenter") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            LogUtil.info("  ✓ NsVipImpl") } catch (e: Exception) { LogUtil.warn("  NsVipImpl 未找到: $e") }

        bindingAudit.report()
        val availability = RuntimeCapabilities.featureEvidence(runtimeCapabilities, TargetNames.isUniversal(gNames),
            doubleTapBindingReady, oledBindingReady, maxQualityBindingCount, speedBindingReady,
            swipeBindingReady, bindingAudit.count("downloadLimitAB"), NativePlaybackHooks.installedTransportCount,
            longPressBindings, touchBindingReady, resumeBindingReady, bindingAudit)
        com.yagay.xhongguo.FeatureAvailabilityRegistry.publishLocal(availability)
        hookInitializationObserved = true
        appCtx?.let {
            initPrefs(it)
            reportHookStatus(it)
        }
        LogUtil.info("installBusinessHooks done"); LogUtil.diagDump(true)
    }

    fun installDemoHooks(module: MainHook, classLoader: ClassLoader) {
        LogUtil.info("demo")
        try { val c = Class.forName("com.yagay.xhongguo.MainActivity", false, classLoader); module.hook(c.getMethod("onCreate", android.os.Bundle::class.java)).setPriority(XposedInterface.PRIORITY_DEFAULT).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).setId("dm").intercept(Hooker { chain -> chain.proceed() }); LogUtil.info("demo ok") } catch (e: Exception) { LogUtil.error("demo", e) }
    }
}
