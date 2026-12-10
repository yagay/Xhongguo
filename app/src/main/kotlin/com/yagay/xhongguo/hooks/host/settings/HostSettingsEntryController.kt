package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.yagay.xhongguo.LogUtil

/** Owns module entry discovery/injection in native video menus.
 * The shared SettingsSurface remains the only settings UI. No player or
 * playback state is owned by this adapter. */
internal class HostSettingsEntryController(
    private val mainHandler:Handler,
    private val pkg:()->String,
    private val master:()->Boolean,
    private val longPressEnabled:()->Boolean,
    private val current:()->Activity?,
    private val showPanel:(Context?)->Unit,
    private val collectAllWindows:()->List<View>,
    private val collectUiTexts:(View?,Int)->List<String>
) {
    private val kmpSettings="com.dragon.read.component.biz.impl.mine.settings.KmpSettingsActivity"

    private fun dp(ctx: Context, value: Float): Int = (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private fun nearestSettingsTextColor(root: View?, fallback: Int): Int {
        if (root == null) return fallback
        if (root is TextView) {
            val text = try { root.text?.toString().orEmpty() } catch (_: Throwable) { "" }
            if (text.isNotBlank() && root.textSize > 12f) return try { root.currentTextColor } catch (_: Throwable) { fallback }
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) {
            val c = nearestSettingsTextColor(root.getChildAt(i), fallback)
            if (c != fallback) return c
        }
        return fallback
    }

    // --- Native video long-press menu entry ---
    // Observe the original touch handling and native popup; never consume a gesture.
    private val VIDEO_LONG_PRESS_SETTINGS_TAG = "XHONGGUO_VIDEO_MENU_SETTINGS"
    private val VIDEO_LONG_PRESS_REVEAL_TAG = "XHONGGUO_VIDEO_MENU_REVEAL"
    private fun menuEnabled()=longPressEnabled() || ControlRevealController.menuEnabled()
    private fun nativeActionsPresent()=(!longPressEnabled() || VideoMenuCleaner.hasNativeEntrySince(gVideoPressDownAt)) &&
        (!ControlRevealController.menuEnabled() || VideoMenuCleaner.hasNativeRevealSince(gVideoPressDownAt))
    private val holdTasks=EpochTaskGroup(mainHandler)
    private val menuTasks=EpochTaskGroup(mainHandler)
    private val scheduledMenuRoots=WeakIdentityStore<View,Long>()
    private var scheduledFallbackPress=-1L
    private fun resetMenuTasks() {
        holdTasks.cancel();menuTasks.cancel()
        scheduledMenuRoots.clear();scheduledFallbackPress=-1L
        NativeSettingsMenuHost.clearCandidates()
    }
    fun onDestroyed(a:Activity) {
        NativeSettingsMenuHost.ownerDestroyed(a)
        if(gVideoLongPressOwner?.get()===a) {
            resetMenuTasks()
            gVideoLongPressOwner=null
            gVideoPressActive=false
            gVideoLongPressMenuUntil=0L
        }
    }
    private var gVideoPressActive = false
    private var gVideoPressDownAt = 0L
    private var gVideoPressX = 0f
    private var gVideoPressY = 0f
    private var gVideoLongPressMenuUntil = 0L
    private var gVideoLongPressOwner: java.lang.ref.WeakReference<Activity>? = null
    private var gVideoLastEventDownTime = -1L
    private var gVideoLastEventAt = -1L
    private var gVideoLastEventAction = -1
    private val gVideoMenuInjected = WeakIdentityStore<View, Boolean>()
    private val gVideoMenuStrongLabels = listOf(
        "不感兴趣", "举报", "播放设置", "画质", "清晰度", "倍速", "倍速播放",
        "弹幕", "静音", "音量", "屏幕锁定", "锁屏", "自动连播", "画面比例",
        "播放速度", "视频设置", "不喜欢",
    )
    private val gVideoMenuOtherLabels = listOf(
        "收藏", "分享", "下载", "缓存", "投屏", "复制链接", "反馈",
        "更多操作", "追剧", "选集", "看下一集", "下一集", "截图",
        "定时关闭", "分享剧集",
    )

    private fun isFullSeriesVideoScreen(act: Activity?): Boolean {
        val name = act?.javaClass?.name ?: return false
        return name.startsWith("com.dragon.read.") && (
            name.contains("ShortSeries") || name.contains("ShortVideo") ||
            name.contains("VideoAlbum") || name.contains("FullScreen") ||
            name.contains("Fullscreen") || name.contains("VideoPlay") ||
            name.contains("SeriesPlayer")
        )
    }

    private fun isLikelyVideoScreen(act: Activity?): Boolean {
        val name = act?.javaClass?.name ?: return false
        if (!name.startsWith("com.dragon.read.") || isLikelySettingsActivity(act)) return false
        return name.contains("MainFragmentActivity") || isFullSeriesVideoScreen(act) ||
            name.contains("Video") || name.contains("FeedActivity")
    }

    private fun markVideoLongPressCandidate(activity: Activity, source: String) {
        if (!menuEnabled() || !isLikelyVideoScreen(activity)) return
        val owner = gVideoLongPressOwner?.get()
        if (owner != null && owner !== activity) return
        gVideoLongPressMenuUntil = android.os.SystemClock.uptimeMillis() + 3500L
        LogUtil.incr("videoLongPressCandidate")
        LogUtil.info("视频长按菜单候选: " + source + " | " + activity.javaClass.simpleName)
        scheduleLongPressMenuInjection()
    }

    fun observeVideoLongPress(ev: android.view.MotionEvent?, act: Activity?) {
        val activity = act ?: return
        if (!menuEnabled() || ev == null || !isLikelyVideoScreen(activity)) return

        // A full-series Activity can override dispatchTouchEvent and call super.
        // Observe the event once even when both hooks see the same MotionEvent.
        val action = ev.actionMasked
        if (gVideoLastEventDownTime == ev.downTime &&
            gVideoLastEventAt == ev.eventTime && gVideoLastEventAction == action) return
        gVideoLastEventDownTime = ev.downTime
        gVideoLastEventAt = ev.eventTime
        gVideoLastEventAction = action

        val now = android.os.SystemClock.uptimeMillis()
        val timeout = android.view.ViewConfiguration.getLongPressTimeout().toLong()
        when (action) {
            android.view.MotionEvent.ACTION_DOWN -> {
                resetMenuTasks()
                gVideoPressActive = true
                gVideoPressDownAt = now
                gVideoPressX = ev.x
                gVideoPressY = ev.y
                gVideoLongPressOwner = java.lang.ref.WeakReference(activity)
                gVideoLongPressMenuUntil = 0L
                val captured = gVideoPressDownAt
                // Set the candidate slightly BEFORE the native long-press menu
                // opens. On fullscreen playback it often CANCELs the touch
                // immediately after opening, before our old delayed callback.
                val owner=java.lang.ref.WeakReference(activity)
                holdTasks.postDelayed({
                    val a=owner.get() ?: return@postDelayed
                    if(gVideoPressActive && gVideoPressDownAt==captured &&
                        gVideoLongPressOwner?.get()===a && current()===a && !a.isDestroyed && !a.isFinishing)
                        markVideoLongPressCandidate(a,"hold")
                },(timeout-55L).coerceAtLeast(100L))
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val slop = try {
                    android.view.ViewConfiguration.get(activity).scaledTouchSlop * 1.4f
                } catch (_: Throwable) { 24f }
                if (ev.pointerCount > 1 ||
                    kotlin.math.abs(ev.x - gVideoPressX) > slop ||
                    kotlin.math.abs(ev.y - gVideoPressY) > slop) {
                    gVideoPressActive = false
                    holdTasks.cancel()
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                if (gVideoPressActive && now - gVideoPressDownAt >= timeout - 110L) {
                    markVideoLongPressCandidate(activity, if (action ==
                        android.view.MotionEvent.ACTION_CANCEL) "native-cancel" else "release")
                }
                gVideoPressActive = false
                holdTasks.cancel()
            }
            android.view.MotionEvent.ACTION_POINTER_DOWN -> { gVideoPressActive=false;holdTasks.cancel() }
        }
    }

    fun isInLongPressMenuWindow(): Boolean {
        // Native data insertion is preferred; a verified vertical popup is the only fallback.
        if (!menuEnabled() || !isLikelyVideoScreen(current())) return false
        val owner = gVideoLongPressOwner?.get() ?: return false
        if (owner !== current() || owner.isFinishing || owner.isDestroyed) return false
        val now = android.os.SystemClock.uptimeMillis()
        if (now <= gVideoLongPressMenuUntil) return true
        // Native fullscreen menus may show before long-press ACTION_CANCEL,
        // even when the delayed Runnable has not run yet.
        val timeout = android.view.ViewConfiguration.getLongPressTimeout().toLong()
        return gVideoPressActive &&
            now - gVideoPressDownAt in (timeout - 125L).coerceAtLeast(0L)..(timeout + 550L)
    }

    fun observeNativeMenuWindow(root:View?) {
        val owner=current() ?: return
        if(root!=null && isInLongPressMenuWindow())NativeSettingsMenuHost.observe(owner,root)
    }

    fun openLongPressModuleSettings(act: Activity) {
        // Both Compose and legacy menu rows use the existing shared in-process
        // SettingsSurface. Do not launch the module's standalone activity.
        if (act.isFinishing || act.isDestroyed) return
        showPanel(act)
        if (HostSettingsPanel.showing()) {
            LogUtil.info("视频长按菜单：在红果内打开 X红果设置面板")
            LogUtil.incr("videoLongPressSettingsOpenedInApp")
        }
    }

    /** Native menu action injection is handled by VideoMenuCleaner.
     * Do not append arbitrary views to a popup inferred from its wording. */
    fun scheduleLongPressMenuInjection(
        preferredRoot:View?=null,dismissMenu:()->Unit={}
    ) {
        if(!isInLongPressMenuWindow() || nativeActionsPresent())return
        if(preferredRoot!=null)observeNativeMenuWindow(preferredRoot)
        // No legacy visual fallback. Leave the official menu unchanged.
    }

    private fun isLikelySettingsActivity(act: Activity?): Boolean {
        if (act == null) return false
        val name = try { act.javaClass.name } catch (_: Throwable) { return false }
        if (name == "com.dragon.read.component.biz.impl.mine.settings.SettingsActivity" ||
            name == kmpSettings) return true
        val lower = name.lowercase()
        return lower.startsWith("com.dragon.read") && lower.contains(".mine.") &&
            (lower.endsWith("settingsactivity") || lower.endsWith("settingactivity"))
    }

}
