package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.SettingsKeys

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

    private val gOledProtectOn get()=runtimeSettings.oled && oledBindingReady

    private val gNotificationMenuOn get()=runtimeSettings.notification

    private const val DOWNLOAD_LIMIT_PREF = "download_limit_unlimit"
    private const val DOWNLOAD_LIMIT_EPISODE_PREF = "download_limit_one_day_episode"
    private const val DOWNLOAD_LIMIT_SERIES_PREF = "download_limit_one_day_series"
    private const val DOWNLOAD_LIMIT_TOTAL_PREF = "download_limit_total_series"
    private var gCurrentActivity: Activity? = null

    @Volatile private var gNames: TargetNames.Names = TargetNames.CN
    @Volatile private var gPkg = TargetNames.CN_PACKAGE
    @Volatile private var gTargetVersionName = "未知"
    @Volatile private var gTargetVersionCode = -1L

    private val mainHandler = Handler(Looper.getMainLooper())
    private var appCtx: Context? = null


    /**
     * Framework snapshots initialize runtime features; the target-local cache
     * preserves legacy readers and is retained if a source becomes unavailable.
     * Permanent writes use the existing allowlisted bridge.
     */
    private var hookInitializationObserved = false
    private var nativeContractObserved = false
    @Volatile private var doubleTapBindingReady = false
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
    private data class AppliedSettings(val values:Map<String,*>,val profile:String,val doubleTap:Boolean,val oled:Boolean,val installation:Long)
    private val settingsInstallation=java.util.concurrent.atomic.AtomicLong()
    private var appliedSettings:AppliedSettings?=null
    private var settingsApplying=false
    private var settingsRecheck=false
    private fun initPrefs(ctx:Context,mirror:Boolean=true) {
        if(android.os.Looper.myLooper()!=mainHandler.looper) {
            val app=ctx.applicationContext
            mainHandler.post { initPrefs(app,mirror) }
            return
        }
        if(settingsApplying) {
            settingsRecheck=true
            return
        }
        settingsApplying=true
        try { applySettingsSnapshot(ctx,mirror) }
        finally {
            settingsApplying=false
            if(settingsRecheck) {
                settingsRecheck=false
                mainHandler.post { applyMirroredSettings(ctx.applicationContext) }
            }
        }
    }
    private fun applySettingsSnapshot(ctx:Context,mirror:Boolean) {
        DexContractDiscovery.attach(ctx)
        reportHookStatus(ctx)
        val prefs=settingsMirror.attach(ctx,mirror)

        // onPackageReady may happen before ActivityThread.currentApplication
        // exists. Activity.onCreate/onResume always call initPrefs once a real
        // Context is available, so attach the passive probe at this point.
        // It remains independent of the master feature switch.
        OfficialPlaybackProbe.attach(ctx.applicationContext)
        val snapshot=AppliedSettings(prefs.all.toMap(),gNames.profileId,doubleTapBindingReady,oledBindingReady,settingsInstallation.get())
        MessageHookAudit.settings(snapshot.values)
        val previous=appliedSettings
        if(previous==snapshot && !RuntimeSettingsEngine.hasPending())return
        FeatureTrace.initialize(ctx,prefs)
        val changed=if(previous==null)emptySet() else RuntimeSettingsDelta.changed(previous.values,snapshot.values)
        val full=previous==null || previous.profile!=snapshot.profile || previous.installation!=snapshot.installation || "master_on" in changed
        com.yagay.xhongguo.MineMenuPolicy.remember(snapshot.values.keys)
        val values=RuntimeSettingsValues(snapshot.values)
        runtimeSettings=RuntimeFeatureSettings.read(values)
        NativeBottomTabCleaner.seed(values,runtimeSettings)
        NativeHomeHeaderCleaner.restoreOnPause(runtimeSettings.restorePause)
        configureVideoFill()
        mainHandler.post { gCurrentActivity?.let { LandscapePlaybackControls.reconcile(it,runtimeSettings.master && runtimeSettings.landscapeReverse) }; NativeHomeNavigation.refreshBadge(gCurrentActivity,runtimeSettings.master && runtimeSettings.hideMineBadge) }
        ControlRevealController.configure(runtimeSettings.master,runtimeSettings.menuReveal,{gCurrentActivity}) { legacyUi.toggleControlReveal() }
        val configured=RuntimeSettingsDelta.configure(changed,full)
        RuntimeSettingsEngine.apply(ctx,values,runtimeSettings,snapshot.values,configured,full,!mirror) { group,before,delta->
            reconcileRuntimeGroup(ctx,group,before,delta)
        }

        // The generic View/Window and Android navigation hooks have no
        // dependence on old obfuscated IDs. Only unsafe hardcoded navigation
        // and toolbar substitutions are guarded at their call sites.
        // Never silently disable user-selected feature preferences based on
        // a missing legacy compatibility entry.
        appliedSettings=snapshot
    }

    private fun applyMirroredSettings(context:Context) {
        if(android.os.Looper.myLooper()!=mainHandler.looper) {
            mainHandler.post { applyMirroredSettings(context.applicationContext) };return
        }
        if(settingsApplying) { settingsRecheck=true;return }
        com.yagay.xhongguo.RuntimeStatus.report(context,"settings_sync")
        initPrefs(context,mirror=false)
    }

    private fun reconcileRuntimeGroup(context:Context,group:RuntimeSettingsDelta.Group,before:Map<String,*>?,delta:Set<String>) {
        when(group) {
            RuntimeSettingsDelta.Group.CLEANUP -> {
                val previous=before?.let { RuntimeFeatureSettings.read(it) }
                // Reconcile only stale claims on the next scan; do not flash every
                // already hidden control when an unrelated option changes.
                if(!gMasterOn || !PlayerControlCleaner.active())PlayerControlCleaner.restore("settings-disabled")
                if(previous?.restorePause!=gRestoreControlsOnPause || "master_on" in delta || "restore_controls_pause" in delta)
                    legacyUi.reconcilePauseRestore()
                legacyUi.invalidateMineScan()
                if(legacyUi.isShoppingMallDisabled()) {
                    legacyUi.invalidateShoppingScan()
                    mainHandler.post { legacyUi.scanShoppingTabIfNeeded(gCurrentActivity,force=true) }
                } else legacyUi.restoreShoppingTabViews()
                // Compare persisted old flags too: an Activity resume may already
                // have applied the new snapshot before the observer callback.
                val wasControls=previous?.let { it.master && it.controls }==true
                val wasPlayer=previous?.let { it.master && it.player }==true
                if(!gMasterOn || (wasControls && !gControlOn)) {
                    legacyUi.restoreAllSavedViews()
                    legacyUi.restoreToolbarVisibility()
                } else if(wasPlayer && !gPlayerOn) {
                    legacyUi.restoreToolbarVisibility()
                }
                legacyUi.applyToCurrent()
            }
            RuntimeSettingsDelta.Group.PRESENTATION -> if("mini_audio_bar_theme" in delta)InAppAudioBar.refresh()
            RuntimeSettingsDelta.Group.WINDOW -> gCurrentActivity?.let { activity ->
                if(gMasterOn && gStatusOn)applyCleanTop(activity) else showStatusBar(activity)
                if(gMasterOn && gNavBarOff)applyNavBar(activity) else showNavBar(activity)
            }
            RuntimeSettingsDelta.Group.NOTIFICATION -> createNotification(context)
            RuntimeSettingsDelta.Group.QUALITY -> {
                if(before?.get(SettingsKeys.MAX_QUALITY)==true && !gMaxQualityOn)NativePlaybackQuality.reset()
            }
            RuntimeSettingsDelta.Group.SPEED -> scheduleDefaultSpeedApply("module-settings")
            RuntimeSettingsDelta.Group.OTHER -> Unit
        }
    }

    private fun savePref(key:String,value:Boolean,context:Context?=appCtx ?: gCurrentActivity?.applicationContext) {
        val ctx=context ?: return
        val prefs=gPrefs ?: return
        com.yagay.xhongguo.SettingsWriteDispatcher.submit({
            ModuleSettingsStore.saveFromTarget(ctx,prefs,mapOf(key to value))
        }) { ok->
            if(ok)applyMirroredSettings(ctx)
            else LogUtil.warn("永久设置保存失败，保留原配置 key="+key)
        }
    }

    private val speedController=PlayerSpeedController(
        { defaultSpeedEnabledNow() },{ gDefaultSpeed },{ gCurrentActivity },{ runtimeSettings.lockSpeed }
    )
    private fun defaultSpeedPercent()=PlayerSpeedController.percent(gDefaultSpeed)
    private fun defaultSpeedEnabledNow()=gMasterOn && gDefaultSpeedOn
    private fun scheduleDefaultSpeedApply(reason:String)=speedController.schedule(reason)


    private fun legacySettingsFile():java.io.File {
        val dir=runCatching { appCtx?.applicationInfo?.dataDir }.getOrNull() ?: "/data/user/0/$gPkg"
        return java.io.File(dir,"shared_prefs/${ModuleSettingsStore.PREF_FILE}.xml")
    }
    private fun downloadLimitsNow():NativeDownloadConfig.Limits? {
        val settings=runtimeSettings
        val values=settingsMirror.latestValues(LegacyPreferenceSnapshot.read(legacySettingsFile()))
        if((values["master_on"] as? Boolean ?: settings.master)!=true ||
            (values[DOWNLOAD_LIMIT_PREF] as? Boolean ?: settings.downloadUnlimited)!=true)return null
        fun clean(key:String,default:Int)=(values[key] as? Int ?: default).coerceIn(1,999_999_999)
        return NativeDownloadConfig.Limits(clean(DOWNLOAD_LIMIT_EPISODE_PREF,settings.dailyEpisode),
            clean(DOWNLOAD_LIMIT_SERIES_PREF,settings.dailySeries),clean(DOWNLOAD_LIMIT_TOTAL_PREF,settings.totalSeries))
    }

    private fun configureVideoFill() {
        val s=runtimeSettings
        VideoFillController.configure(s.master,s.portraitFill,s.landscapeFill) { gCurrentActivity }
    }

    private fun publishNativeEngine(engine: Any, action: String, activity: Activity?) {
        val event=PlaybackEvent.capture(engine,action,activity)
        PlaybackEventHub.publish(event)
        // A feature can synchronously cause a replacement or a newer pause/play.
        if(!event.current())return
        VideoFillController.refreshLater()
        if (action == "play") com.yagay.xhongguo.RuntimeStatus.report(activity ?: appCtx, "playback")
        if (TargetNames.isUniversal(gNames)) {
            if (gCurrentActivity === activity) {
                when(event.kind) {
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

    private fun observeNativeEngine(engine:Any?,action:String,activity:Activity?,terminal:NativePlaybackSession.TerminalObservation?) {
        NativePlaybackSession.observe(engine,action,activity,{ gCurrentActivity },::publishNativeEngine,terminal)
    }

    /**
     * 0 = three-button, 1 = two-button, 2 = gesture navigation.
     * Use both secure settings and framework overlay: if either indicates
     * buttons, preserve the button bar. Unknown modes are treated as buttons.
     */
    private val legacyUi:LegacyUiController by lazy {
        LegacyUiController(mainHandler,{runtimeSettings},{gPkg},{gCurrentActivity},
            {systemBars.keepNativeNavigation()},
            { a,reason,refresh->systemBars.reapplyAfterWindowModeChange(a,reason,refresh) })
    }
    private val systemBars:SystemBarsController by lazy { SystemBarsController(mainHandler,{ runtimeSettings },
        { gPkg },{ appCtx ?: gCurrentActivity },{ gCurrentActivity },legacyUi::refreshShortVideoWindowLayout) }
    private fun isGestureNavigation(ctx:Context?)=systemBars.isGestureNavigation(ctx)
    private fun shouldHideStatusBar()=systemBars.shouldHideStatusBar()
    private fun applyCleanTop(act:Activity?)=systemBars.applyCleanTop(act)
    private fun showStatusBar(act:Activity?)=systemBars.showStatusBar(act)
    private fun applyNavBar(act:Activity?)=systemBars.applyNavBar(act)
    private fun showNavBar(act:Activity?)=systemBars.showNavBar(act)
    private fun reapplyAfterWindowModeChange(act:Activity?,reason:String,refreshLayout:Boolean=true)=
        systemBars.reapplyAfterWindowModeChange(act,reason,refreshLayout)


    private fun createNotification(ctx:Context)=ModuleShortcutNotification.publish(ctx,gNotificationMenuOn,gMasterOn,gPkg)
    private fun ensureReceiver(ctx:Context)=ModuleShortcutNotification.register(ctx,gPkg,
        { doToggle(ctx) },::openPanel,{ restartApp(ctx) })
    private fun doToggle(ctx: Context) {
        savePref("master_on", !gMasterOn,ctx)
        LogUtil.info("总开关 → $gMasterOn")
    }
    private fun restartApp(ctx: Context) { try { val i = ctx.packageManager.getLaunchIntentForPackage(gPkg); if (i != null) { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK); ctx.startActivity(i) }; mainHandler.postDelayed({ android.os.Process.killProcess(android.os.Process.myPid()) }, 1000) } catch (_: Exception) {} }

    private fun dp(ctx:Context,value:Float)=(value*ctx.resources.displayMetrics.density+0.5f).toInt()
    private val settingsEntry by lazy { HostSettingsEntryController(mainHandler,{gPkg},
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
        val (matched, observed)=com.yagay.xhongguo.VerifiedVersionDisplay.evidenceLines(
            com.yagay.xhongguo.FeatureAvailabilityRegistry.snapshot(ctx,gPkg))
        return "当前安装版本："+display.installedVersion(version,gTargetVersionCode)+
            "\n功能匹配："+matched+"\n真机观察："+observed+"\n\n"+display.summary
    }

    private fun showPanel(ctx:Context?) {
        val act=(ctx as? Activity) ?: gCurrentActivity ?: return
        val prefs=gPrefs ?: return
        HostSettingsPanel.show(act,prefs,{ targetCompatLabel(act) }) {
            applyMirroredSettings(act.applicationContext)
        }
    }
    private fun openPanel() { mainHandler.post { showPanel(gCurrentActivity) } }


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

    private val installedScopes = WeakIdentityStore<ClassLoader, MutableSet<String>>()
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
    internal fun reconcileLandscapeTap(a:Activity,source:String) {
        if(gCurrentActivity!==a || !runtimeSettings.master ||
            runtimeSettings.landscapeDoubleTapMode!=com.yagay.xhongguo.VideoGesturePolicy.PLAY_PAUSE)return
        NativePlaybackSession.reconcileLandscape(a,source,::publishNativeEngine)
    }
    internal fun scheduleLandscapeTapCheck(source:String,activity:Activity?=gCurrentActivity) {
        val a=activity ?:return
        if(!runtimeSettings.master || runtimeSettings.landscapeDoubleTapMode!=com.yagay.xhongguo.VideoGesturePolicy.PLAY_PAUSE ||
            !LandscapePlaybackControls.isLandscape(a) || NativePlaybackSession.currentFor(a)!=null)return
        val ref=java.lang.ref.WeakReference(a)
        mainHandler.post { ref.get()?.let { reconcileLandscapeTap(it,source) } }
    }
    private fun afterHostEnter(a:Activity,created:Boolean) {
        scheduleLandscapeTapCheck("enter",a)
        VideoFillController.refreshLater()
        LandscapePlaybackControls.reconcile(a,runtimeSettings.master && runtimeSettings.landscapeReverse)
        NativeHomeNavigation.refreshBadge(a,runtimeSettings.master && runtimeSettings.hideMineBadge)
        NativeHomeHeaderCleaner.refresh()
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
        if(pkg!=TargetNames.CN_PACKAGE)return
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
        gPkg = pkg
        // Framework preferences are readable before a host Application exists.
        // Do not wait for the module app provider or the DEX discovery worker.
        val framework=runCatching { module.getRemotePreferences(com.yagay.xhongguo.RemoteConfigPolicy.GROUP) }
            .onFailure { LogUtil.warn("框架配置不可用: "+it.javaClass.simpleName) }.getOrNull()
        settingsMirror.bindFramework(framework)
        settingsMirror.frameworkSnapshot()?.let {
            val startupValues=RuntimeSettingsValues(it.values)
            runtimeSettings=RuntimeFeatureSettings.read(startupValues)
            NativeBottomTabCleaner.seed(startupValues,runtimeSettings)
            configureVideoFill()
            ControlRevealController.configure(runtimeSettings.master,runtimeSettings.menuReveal,{gCurrentActivity}) { legacyUi.toggleControlReveal() }
            LogUtil.info("运行配置: 冷启动框架快照 revision="+it.revision)
        }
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
        settingsInstallation.incrementAndGet()
        FeatureFaultGuard.reset()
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
            " | appBottomLayout=runtime-structure")
        if (TargetNames.isUniversal(gNames)) {
            LogUtil.info("通用 Hook 已启用：无旧版资源 ID、旧版混淆方法或版本猜测；" +
                "逐项按运行时接口安装，未发现则跳过")
        }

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
        runCatching {
            val values=gPrefs?.all ?: settingsMirror.frameworkSnapshot()?.values ?:return@runCatching
            if(HostHotfixPolicy.enabled(values))
                HostHotfixPolicy.install(classLoader,NativeHookRegistrar(module,bindingAudit))
        }.onFailure { LogUtil.warn("热更新入口未注册 "+it.javaClass.simpleName) }
        val startup=StartupHookPorts(mainHandler,bindingAudit)
        var nativeMenuBindings=0
        var popupBindings=0
        fun syncMenuBindings() { longPressBindings=nativeMenuBindings+popupBindings }
        startup.port("audio-focus",{ NativeHookRegistrar.registered("xhNativeAudioFocusRequest") && NativeHookRegistrar.registered("xhNativeAudioFocusAbandon") }) { AudioFocusCoordinator.install(module) }
        val sharedNative=NativeFeatureInstaller.SharedPorts(module,classLoader,pkg,detected.first,bindingAudit,
            ::publishNativeEngine,{ gVideoLongPressSettingsOn },{
                val activity=gCurrentActivity
                if(activity!=null && !activity.isFinishing && !activity.isDestroyed)settingsEntry.openLongPressModuleSettings(activity)
            },{ appCtx ?: gCurrentActivity?.applicationContext }) { nativeMenuBindings=1;syncMenuBindings() }
        NativeFeatureInstaller.install(module,classLoader,pkg,detected.first,bindingAudit,{ gCurrentActivity },startup,sharedNative)
        val registrar=NativeHookRegistrar(module,bindingAudit)
        if(pkg==TargetNames.CN_PACKAGE) {
            NativeLandscapeCapability.install(classLoader,registrar)
            NativeHomeNavigation.install(classLoader,registrar,{gPrefs?.all ?: settingsMirror.frameworkSnapshot()?.values.orEmpty()},{runtimeSettings.master && runtimeSettings.hideMineBadge})
            LandscapePlaybackControls.install(classLoader,registrar,{runtimeSettings.master && runtimeSettings.landscapeReverse})
            VideoDoubleTapDispatch.installCommentEvidence(classLoader,registrar)
        }
        // Application creation is earlier than Activity creation and also
        // covers download/service-only processes. Use a stable framework
        // lifecycle method; never invoke Application.onCreate twice.
        startup.port("runtime-config-bootstrap",{ bindingAudit.count("runtime-config-bootstrap")>0 }) {
            val method=android.app.Instrumentation::class.java.getDeclaredMethod(
                "callApplicationOnCreate",android.app.Application::class.java)
            registrar.exact(method,"runtime-config-bootstrap","xhRuntimeConfigApplication") { chain->
                val app=chain.getArg(0) as? android.app.Application
                if(app!=null && app.packageName==pkg)FeatureFaultGuard.run("runtime-config-bootstrap") {
                    appCtx=app.applicationContext ?: app
                    DexContractDiscovery.bootstrapShortcuts(appCtx!!,classLoader,module,bindingAudit)
                    initPrefs(appCtx!!)
                }
                chain.proceed()
            }
        }
        // Initial registration and late DEX discovery use the same complete snapshot.
        fun currentAvailability()=RuntimeCapabilities.featureEvidence(runtimeCapabilities,TargetNames.isUniversal(gNames),
            doubleTapBindingReady,oledBindingReady,maxQualityBindingCount,speedBindingReady,
            swipeBindingReady,bindingAudit.count("downloadLimitAB")+bindingAudit.count(NativeDownloadConfig.ROUTE),NativePlaybackHooks.installedTransportCount,
            longPressBindings,touchBindingReady,resumeBindingReady,bindingAudit)

        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?):Int =
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?) =
            registrar.constructors(clazz,hookId,block)

        startup.port("navigation",{ bindingAudit.count("native-bottom-background")>0 }) { legacyUi.installNavigation(module,classLoader,pkg,bindingAudit,registrar) }

        fun installOled() {
            if(oledBindingReady)return
            // Package metadata may not be available until the host attaches.
            val target=detectTargetPackageVersion(pkg)
            oledBindingReady=NativeOledActions.install(module,classLoader,target.first,target.second,bindingAudit) {
                gMasterOn && gOledProtectOn
            }
        }

        // Bind verified listener instances before native gesture registration;
        // background DEX discovery remains an independent supplemental source.
        val installedDoubleTaps=java.util.concurrent.ConcurrentHashMap.newKeySet<java.lang.reflect.Method>()
        val doubleTapInstallLock=Any()
        fun installDoubleTap(method:java.lang.reflect.Method,source:String):Boolean = synchronized(doubleTapInstallLock) {
            if(method in installedDoubleTaps)return@synchronized true
            val ok=bindingAudit.attempt("video-double-tap",method.toGenericString()) {
                NativeHookRegistrar.install(module,method,"disableVideoDoubleTap_"+installedDoubleTaps.size,Hooker { chain->
                        val config=runtimeSettings
                        val surface=if(config.master)FeatureFaultGuard.prepare("video-double-tap-surface") {
                            VideoDoubleTapDispatch.resolve(chain.thisObject,gCurrentActivity)
                        } else null
                        if(surface==null)chain.proceed() else {
                            val landscape=surface.landscape
                            val mode=if(landscape)config.landscapeDoubleTapMode else config.portraitDoubleTapMode
                            com.yagay.xhongguo.FeatureTrace.featureBatched(com.yagay.xhongguo.VideoGesturePolicy.key(landscape),
                                com.yagay.xhongguo.FeatureTrace.Stage.OBSERVED,
                                "surface="+surface.source+" portrait="+config.portraitDoubleTapMode+" landscape="+config.landscapeDoubleTapMode+" selected="+mode)
                            if(mode==com.yagay.xhongguo.VideoGesturePolicy.OFFICIAL)chain.proceed() else {
                                val event=chain.getArg(0) as? android.view.MotionEvent
                                VideoDoubleTapDispatch.consume(method,event,mode,surface.activity,landscape)
                                true
                            }
                        }
                    })
            }
            if(ok) {
                installedDoubleTaps.add(method)
                doubleTapBindingReady=true
                LogUtil.info("视频双击: bound source=$source route="+method.declaringClass.name+"."+method.name)
            }
            ok
        }
        if(pkg==TargetNames.CN_PACKAGE) {
            NativeDoubleTapBootstrap.install(classLoader,registrar,::installDoubleTap)
            DexContractDiscovery.arm(pkg,classLoader) { ctx,methods,popup,quality,controller,prepared,live,evidence->
                val publication=DiscoveredFeaturePublication(bindingAudit) { id,error ->
                    com.yagay.xhongguo.FeatureTrace.route(id,com.yagay.xhongguo.FeatureTrace.Stage.ERROR,error.javaClass.simpleName)
                }
                fun port(id:String,work:()->Unit)=publication.port(id,work)
                fun port(id:String,ready:()->Boolean,work:()->Unit)=publication.port(id,ready,work)
                EpisodeNavigator.invalidateControls()
                port("dex-publish:native-tab-switch",{ bindingAudit.count(NativeTabSwitchContract.ROUTE)>0 }) {
                    NativeTabSwitchContract.install(classLoader,registrar,{ gMasterOn && InAppPlaybackContinuity.enabled },
                        legacyUi::beforeDiscoveredNativeTabSwitch)
                }
                if(NativeLandscapeCapability.discovered(classLoader))port("dex-publish:portrait-landscape-capability",{ bindingAudit.count(NativeLandscapeCapability.ROUTE)>=2 }) {
                    NativeLandscapeCapability.install(classLoader,registrar)
                }
                sharedNative.register("timeline",publication::port)
                sharedNative.register("mine",publication::port)
                if(HomeDrawerGame.discovered(classLoader))port("dex-publish:home-drawer-sections",{ bindingAudit.count(HomeDrawerGame.ROUTE)>0 }) {
                    HomeDrawerGame.install(classLoader,registrar)
                }
                port("dex-publish:mine-shortcuts",{ NativeMineMenu.shortcutsBound }) {
                    NativeMineMenu.installShortcuts(module,classLoader,bindingAudit)
                }
                if(NativeSettingsRows.discovered(classLoader))port("dex-publish:official-settings-cleanup",{ NativeSettingsRows.ready() }) {
                    NativeSettingsRows.install(ctx,classLoader,registrar) { gPrefs?.all ?: settingsMirror.frameworkSnapshot()?.values.orEmpty() }
                }
                sharedNative.register("video-menu",publication::port)
                port("dex-publish:download-ab",{ bindingAudit.count("downloadLimitAB")>0 }) {
                    NativeDownloadConfig.installAb(module,classLoader,bindingAudit,::downloadLimitsNow)
                }
                port("dex-publish:download-config",{ bindingAudit.count(NativeDownloadConfig.ROUTE)>0 }) {
                    NativeDownloadConfig.installDiscovered(module,classLoader,bindingAudit,::downloadLimitsNow)
                }
                NativeAdFeatureInstaller.discovered(module,classLoader,bindingAudit,live,::adEnabled,publication::port)
                port("dex-publish:oled",{ oledBindingReady }) { installOled() }
                port("dex-publish:refresh",{ bindingAudit.count(NativeFeedRefresh.ROUTE)>0 }) {
                    if(NativeFeedRefresh.install(module,classLoader,bindingAudit) { runtimeSettings.master && runtimeSettings.refresh }) {
                        swipeBindingReady=true
                    }
                }
                sharedNative.register("metadata",publication::port)
                sharedNative.register("feed-entry",publication::port)
                NativeFeatureInstaller.refreshDiscoveredPresentation(module,classLoader,pkg,detected.first,bindingAudit,publication)
                if(pkg==TargetNames.CN_PACKAGE) {
                    port("dex-publish:home-pager-response",{ bindingAudit.count(NativeHomePagerFilter.RESPONSE_ROUTE)>0 }) {
                        NativeHomePagerFilter.installDiscoveredResponse(classLoader)
                    }
                    port("dex-publish:kmp-download-selection",{ bindingAudit.count(NativeDownloadQuality.SELECTION_ROUTE)>0 }) {
                        NativeDownloadQuality.installDiscoveredSelection(classLoader,registrar) { runtimeSettings.let { it.master && it.downloadMaxQuality } }
                    }
                }
                sharedNative.register("series-mini",publication::port)
                port("dex-publish:swipe",{ NativeSwipePerformanceController.bindingReady() }) { NativeSwipePerformanceController.install(module,classLoader,bindingAudit,
                    { if(gMasterOn)gCurrentActivity else null }) }
                port("dex-publish:quality",{ quality!=null && bindingAudit.count("quality-native-play")>0 && (controller==null || bindingAudit.count("quality-controller-model")>0) }) {
                    if(quality!=null && NativePlaybackQuality.install(module,classLoader,bindingAudit,quality)) {
                        NativePlaybackQuality.installPrepared(module,classLoader,bindingAudit,prepared)
                        if(controller!=null)NativePlaybackQuality.installController(module,classLoader,bindingAudit,controller,quality)
                    }
                }
                port("dex-publish:speed",{ bindingAudit.count("defaultSpeedNativeWrapper")>0 }) {
                    if(TargetNames.isUniversal(gNames) && speedController.installNativeWrapper(classLoader,registrar))speedBindingReady=true
                }
                port("dex-publish:danmaku",{ popup!=null && DanmakuMenuCleaner.installed() }) { if(popup!=null)DanmakuMenuCleaner.installResolved(module,classLoader,popup,bindingAudit) }
                port("dex-publish:double-tap",{ methods.isNotEmpty() && methods.all { it in installedDoubleTaps } }) {
                    methods.forEach { installDoubleTap(it,"dex") }
                    doubleTapBindingReady=installedDoubleTaps.isNotEmpty()
                }
                // A late DEX result can satisfy startup ports after their original retry window.
                startup.retryDiscovered()
                // Status publication is not a native hook registration.
                if(hookInitializationObserved)com.yagay.xhongguo.FeatureAvailabilityRegistry.updateLocal(ctx,currentAvailability())
                publication.finish()
            }
        }

        // Install the SDK fallback immediately. A DEX-verified native
        // prepare scope suppresses this fallback only for its own engine/model.
        startup.port("quality",{ maxQualityBindingCount>0 }) { maxQualityBindingCount=NativePlaybackQuality.installModelBinding(module,classLoader,bindingAudit) }

        startup.port("popup-menu",{ popupBindings>0 }) {
            popupBindings=HostPopupHooks.install(module,classLoader,registrar,settingsEntry,legacyUi::requestMineWindowScan)
            syncMenuBindings()
        }

        startup.port("system-bars",{ bindingAudit.count("multiWindow")>0 && bindingAudit.count("windowConfiguration")>0 }) { systemBars.install(module,classLoader,registrar,legacyUi) }

        startup.port("speed",{ speedBindingReady }) { speedBindingReady=speedController.install(classLoader,registrar) }

        startup.port("videoshop-context",{ bindingAudit.hasPrefix("videoshop-owner-context-") && bindingAudit.hasPrefix("videoshop-owner-layer-") && bindingAudit.count("videoshop-context-pause")>0 }) { NativePlaybackHooks.installContexts(module,classLoader,bindingAudit) }

        // Native transport and actual state confirmation are bound through
        // the audited SDK signatures, independently of obfuscated holders.
        startup.port("playback-transport",{ NativePlaybackHooks.installedTransportCount==NativeHookContract.engineTransport.size && bindingAudit.count("native-state-confirmation")==NativeHookContract.controllerState.size }) { NativePlaybackHooks.install(module,classLoader,
            { gCurrentActivity },::publishNativeEngine,::observeNativeEngine,bindingAudit) }

        startup.port("series-metadata",{ bindingAudit.hasPrefix("xhMediaSeriesModelCtor_") && bindingAudit.hasPrefix("xhMediaSeriesModelAccess_") }) { NativeMetadataHooks.installSeries(module,classLoader,bindingAudit) { gMasterOn && (gSystemMediaOn || PlaybackRuntimeConfig.current().continuity || SeriesEpisodeLabel.active()) } }

        startup.port("fragment-metadata",{ bindingAudit.hasPrefix("xhMetadataLifecycle_") }) { NativeMetadataHooks.installFragment(module,classLoader,bindingAudit) { gMasterOn && (gSystemMediaOn || PlaybackRuntimeConfig.current().continuity || SeriesEpisodeLabel.active()) } }

        startup.port("entity-metadata",{ bindingAudit.hasPrefix("xhMediaEntityBound_") && bindingAudit.hasPrefix("xhMediaEntityChanged_") }) { NativeMetadataHooks.installEntity(module,classLoader,bindingAudit) }

        startup.port("controller-guards",{ bindingAudit.count("videoshop-controller-pause")>0 }) { NativePlaybackHooks.installControllerGuards(module,classLoader,bindingAudit) }

        startup.port("native-player-ui",{ bindingAudit.allRegistered("videoCmd","xhNativeVideoBackgroundPermission") }) { legacyUi.installNativePlayerUi(classLoader,registrar,::scheduleDefaultSpeedApply) }

        startup.port("download-config",{ bindingAudit.count("downloadLimitAB")>0 }) { NativeDownloadConfig.installAb(module,classLoader,bindingAudit,::downloadLimitsNow) }

        // Offline download selection is independent of online resolution and quota settings.
        if(pkg==TargetNames.CN_PACKAGE)NativeDownloadQuality.install(classLoader,registrar) { runtimeSettings.let { it.master && it.downloadMaxQuality } }

        startup.port("gold-box",{ bindingAudit.count("gb")>0 }) {
        try { val c = Class.forName("com.dragon.read.component.biz.impl.BsGoldBoxServiceImpl", false, classLoader); ham(c, "tryAttach", "gb") { chain -> if (adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.COIN)) { AdRuntimeEvidence.record("adGoldBoxBlocked"); null } else chain.proceed() }; LogUtil.info("  ✓ goldBox") } catch (e: Exception) { LogUtil.warn("  BsGoldBoxServiceImpl 未找到") }
        }
        startup.port("pendant",{ bindingAudit.count("pd")>0 }) {
        try { val c = Class.forName("com.bytedance.ug.sdk.novel.pendant.PlanPendantServiceImpl", false, classLoader); ham(c, "triggerEvent", "pd") { chain -> if (adEnabled(com.yagay.xhongguo.AdCleanupPolicy.Category.PENDANT)) { AdRuntimeEvidence.record("adPendantBlocked"); null } else chain.proceed() }; LogUtil.info("  ✓ pendant") } catch (e: Exception) { LogUtil.warn("  PlanPendantServiceImpl 未找到") }
        }


        startup.port("view-hooks",{ bindingAudit.allRegistered("sv","av","inf","native-recycler-bind") }) { legacyUi.installViewHooks(module,classLoader,bindingAudit,registrar) }

        // Prefer the already registered native OnScrollListener implementation.
        // Fall back to independent verified RecyclerView state entry points.
        // Never subclass a host class from the module's own ClassLoader.
        startup.port("scroll-observer",{ bindingAudit.count("vertical-pager-scroll-budget")>0 }) { NativePagerScrollObserver.install(module,classLoader,bindingAudit,
            { if(gMasterOn)gCurrentActivity else null }) }
        startup.port("swipe-performance",{ NativeSwipePerformanceController.bindingReady() }) {
            NativeSwipePerformanceController.install(module,classLoader,bindingAudit,{ if(gMasterOn)gCurrentActivity else null })
        }
        startup.port("touch",{ touchBindingReady }) {
        val touch=HostTouchHooks.install(module,classLoader,bindingAudit,{ runtimeSettings },legacyUi,settingsEntry)
        swipeBindingReady=touch.swipe || bindingAudit.count(NativeFeedRefresh.ROUTE)>0
        touchBindingReady=touch.touch
        }

        startup.port("activity-lifecycle",{ resumeBindingReady }) {
        resumeBindingReady=HostActivityHooks.install(module,classLoader,registrar,mainHandler,settingsEntry,
            {gCurrentActivity},{gCurrentActivity=it},::beforeHostEnter,::afterHostEnter,
            { a->pollUpdatePrompt(a,0) },legacyUi::startPeriodicScan,legacyUi::stopPeriodicScan,
            { reason->legacyUi.refreshVideoPauseState(reason) },
            { a->legacyUi.requestFullScan();applyHostBars(a) },
            { intent->gPkg==TargetNames.CN_PACKAGE && PromotionLaunchGate.block(intent,::adEnabled) },
            { intent->legacyUi.isShoppingMallDisabled() && legacyUi.isShoppingActivityIntent(intent) })
        }


        NativeAdFeatureInstaller.startup(module,classLoader,bindingAudit,pkg==TargetNames.CN_PACKAGE,::adEnabled,startup::port)


        startup.port("oled-actions",{ oledBindingReady },::installOled)

        // Restore original main opt-in behavior without adding new host mappings.
        startup.port("existing-feature-1",{ bindingAudit.allRegistered("vipIsVip","vipAny","vipRead","vipSeries","vipNoAd","vipNoAdS") && NativeHookRegistrar.registered("vipGetAll") && NativeHookRegistrar.registeredPrefix("vipGetInfo_") }) {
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
                c.declaredMethods.filter { it.name == "getVipInfo" }.forEachIndexed { i, m -> try { NativeHookRegistrar.install(module,m,"vipGetInfo_$i",Hooker { chain -> if (gMasterOn && gVipOn) fakeModel() else chain.proceed() }) } catch (_: Exception) {} }
                NativeHookRegistrar.install(module,c.getDeclaredMethod("getAllVipInfo"),"vipGetAll",Hooker { chain -> if (gMasterOn && gVipOn) java.util.Collections.singletonList(fakeModel()) else chain.proceed() })
                LogUtil.info("  ✓ getVipInfo 模型")
            } catch (e2: Exception) { LogUtil.warn("  getVipInfo 模型 hook 失败: $e2") }
            LogUtil.info("  ✓ VIP 解锁 (PrivilegeManager)") } catch (e: Exception) { LogUtil.warn("  PrivilegeManager 未找到: $e") }
        }

        startup.port("existing-feature-2",{ bindingAudit.count("nsVip")>0 && NativeHookRegistrar.registered("vipGetModel") }) {
        try { val c = Class.forName("com.dragon.read.component.NsUserInfoDependImpl", false, classLoader)
            ham(c, "isVip", "nsVip") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            try {
                val vim = Class.forName("com.dragon.read.user.model.VipInfoModel", false, classLoader)
                val vct = Class.forName("com.dragon.read.rpc.model.VipCommonSubType", false, classLoader)
                val vc = vim.getDeclaredConstructor(String::class.java, String::class.java, String::class.java, Boolean::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, vct)
                vc.isAccessible = true
                val de = vct.getEnumConstants()[0]
                NativeHookRegistrar.install(module,c.getDeclaredMethod("getVipInfoModel"),"vipGetModel",Hooker { chain -> if (gMasterOn && gVipOn) vc.newInstance("2099-12-31 23:59:59", "1", "99999999", true, false, 0, true, de) else chain.proceed() })
                LogUtil.info("  ✓ getVipInfoModel")
            } catch (e2: Exception) { LogUtil.warn("  getVipInfoModel hook 失败: $e2") }
            LogUtil.info("  ✓ NsUserInfoDependImpl.isVip") } catch (e: Exception) { LogUtil.warn("  NsUserInfoDependImpl 未找到: $e") }
        }

        startup.port("existing-feature-3",{ bindingAudit.count("comicVip")>0 }) {
        try { val c = Class.forName("com.dragon.read.component.NsComicAdDependImpl", false, classLoader)
            ham(c, "isVipUser", "comicVip") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            LogUtil.info("  ✓ NsComicAdDependImpl.isVipUser") } catch (e: Exception) { LogUtil.warn("  NsComicAdDependImpl 未找到: $e") }
        }

        startup.port("existing-feature-4",{ bindingAudit.allRegistered("nvVip","nvSpec","nvCenter") }) {
        try { val c = Class.forName("com.dragon.read.component.biz.impl.NsVipImpl", false, classLoader)
            ham(c, "isVip", "nvVip") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "isSpecificVipOrHigher", "nvSpec") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            ham(c, "canShowVipCenter", "nvCenter") { chain -> if (gMasterOn && gVipOn) true else chain.proceed() }
            LogUtil.info("  ✓ NsVipImpl") } catch (e: Exception) { LogUtil.warn("  NsVipImpl 未找到: $e") }
        }

        bindingAudit.report()
        com.yagay.xhongguo.FeatureAvailabilityRegistry.publishLocal(currentAvailability())
        hookInitializationObserved = true
        appCtx?.let {
            initPrefs(it)
            reportHookStatus(it)
        }
        appCtx?.let { DexContractDiscovery.bootstrapShortcuts(it,classLoader,module,bindingAudit) }
        startup.finish {
            settingsInstallation.incrementAndGet()
            com.yagay.xhongguo.FeatureAvailabilityRegistry.publishLocal(currentAvailability())
            appCtx?.let { initPrefs(it);reportHookStatus(it) }
        }
        LogUtil.info("installBusinessHooks done"); LogUtil.diagDump(true)
    }

    fun installDemoHooks(module: MainHook, classLoader: ClassLoader) {
        LogUtil.info("demo")
        try { val c = Class.forName("com.yagay.xhongguo.MainActivity", false, classLoader); NativeHookRegistrar.install(module,c.getMethod("onCreate", android.os.Bundle::class.java),"dm",Hooker { chain -> chain.proceed() }); LogUtil.info("demo ok") } catch (e: Exception) { LogUtil.error("demo", e) }
    }
}
