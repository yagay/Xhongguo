package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.graphics.Color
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

    private data class PanelPalette(
        val page: Int,
        val surface: Int,
        val surfaceAlt: Int,
        val text: Int,
        val textSecondary: Int,
        val accent: Int,
        val accentSoft: Int,
        val divider: Int,
        val switchOffThumb: Int,
        val switchOffTrack: Int,
        val switchOnTrack: Int,
    )

    private fun safeRgb(r: Int, g: Int, b: Int): Int = Color.rgb(r, g, b)
    private fun safeArgb(a: Int, r: Int, g: Int, b: Int): Int = Color.argb(a, r, g, b)
    private fun dp(ctx: Context, value: Float): Int = (value * ctx.resources.displayMetrics.density + 0.5f).toInt()

    private fun panelPalette(ctx: Context): PanelPalette {
        val night = ((ctx.resources.configuration.uiMode and 0x30) == 0x20)
        return if (night) {
            PanelPalette(
                page = safeRgb(15, 17, 20),
                surface = safeRgb(25, 28, 32),
                surfaceAlt = safeRgb(35, 39, 45),
                text = safeRgb(245, 247, 250),
                textSecondary = safeRgb(167, 175, 186),
                accent = safeRgb(255, 107, 74),
                accentSoft = safeRgb(52, 35, 31),
                divider = safeArgb(30, 255, 255, 255),
                switchOffThumb = safeRgb(210, 214, 220),
                switchOffTrack = safeRgb(84, 90, 99),
                switchOnTrack = safeRgb(151, 72, 55),
            )
        } else {
            PanelPalette(
                page = safeRgb(246, 247, 249),
                surface = safeRgb(255, 255, 255),
                surfaceAlt = safeRgb(241, 243, 246),
                text = safeRgb(23, 25, 28),
                textSecondary = safeRgb(108, 115, 126),
                accent = safeRgb(255, 90, 60),
                accentSoft = safeRgb(255, 237, 232),
                divider = safeArgb(20, 0, 0, 0),
                switchOffThumb = safeRgb(247, 247, 248),
                switchOffTrack = safeRgb(194, 199, 206),
                switchOnTrack = safeRgb(255, 168, 150),
            )
        }
    }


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
    private val holdTasks=EpochTaskGroup(mainHandler)
    private val menuTasks=EpochTaskGroup(mainHandler)
    private val scheduledMenuRoots=WeakIdentityStore<View,Long>()
    private var scheduledFallbackPress=-1L
    private fun resetMenuTasks() {
        holdTasks.cancel();menuTasks.cancel()
        scheduledMenuRoots.clear();scheduledFallbackPress=-1L
    }
    fun onDestroyed(a:Activity) {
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
        if (!longPressEnabled() || !isLikelyVideoScreen(activity)) return
        val owner = gVideoLongPressOwner?.get()
        if (owner != null && owner !== activity) return
        gVideoLongPressMenuUntil = android.os.SystemClock.uptimeMillis() + 3500L
        LogUtil.incr("videoLongPressCandidate")
        LogUtil.info("视频长按菜单候选: " + source + " | " + activity.javaClass.simpleName)
        scheduleLongPressMenuInjection()
    }

    fun observeVideoLongPress(ev: android.view.MotionEvent?, act: Activity?) {
        val activity = act ?: return
        if (!longPressEnabled() || ev == null || !isLikelyVideoScreen(activity)) return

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
        if (!longPressEnabled() || !isLikelyVideoScreen(current())) return false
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

    private fun nativeMenuLabels(root: View): Pair<Int, Int> {
        val texts = collectUiTexts(root, 8).map { it.trim().replace(" ", "") }
        val strong = gVideoMenuStrongLabels.count { label ->
            texts.any { it == label || it.startsWith(label + "：") }
        }
        val other = gVideoMenuOtherLabels.count { label ->
            texts.any { it == label || it.startsWith(label + "：") }
        }
        return strong to other
    }

    private fun containsVideoMenuEntry(root: View?): Boolean {
        if (root == null) return false
        if (root.tag == VIDEO_LONG_PRESS_SETTINGS_TAG) return true
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                if (containsVideoMenuEntry(root.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun isNativeVideoMenuPanel(v: ViewGroup): Boolean {
        if (v.visibility != View.VISIBLE || v.alpha < 0.2f || v.childCount < 2) return false
        val dm = v.resources.displayMetrics
        val density = dm.density.coerceAtLeast(0.1f)
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width < dm.widthPixels * 0.35f ||
            height < 70f * density || height > dm.heightPixels * 0.85f) return false
        val (strong, other) = nativeMenuLabels(v)
        // Require at least two native video commands. A single Share or Like
        // icon on the player is never enough to inject into the video itself.
        return strong >= 2 || (strong >= 1 && other >= 1)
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

    private fun createLongPressSettingsRow(
        act: Activity, parent: ViewGroup, dismissMenu: () -> Unit,
    ): View {
        val palette = panelPalette(act)
        val textColor = nearestSettingsTextColor(parent, palette.text)
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(act, 16f), 0, dp(act, 16f), 0)
            minimumHeight = dp(act, 48f)
            tag = VIDEO_LONG_PRESS_SETTINGS_TAG
            isClickable = true
            isFocusable = true
            try {
                val attr = android.util.TypedValue()
                if (act.theme.resolveAttribute(android.R.attr.selectableItemBackground, attr, true)
                    && attr.resourceId != 0) setBackgroundResource(attr.resourceId)
            } catch (_: Throwable) {}
            addView(TextView(act).apply {
                text = "⚙"
                textSize = 19f
                setTextColor(textColor)
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
            }, LinearLayout.LayoutParams(dp(act, 32f), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(TextView(act).apply {
                text = "X红果设置"
                textSize = 15f
                setTextColor(textColor)
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            setOnClickListener {
                try { dismissMenu() } catch (_: Throwable) {}
                openLongPressModuleSettings(act)
            }
        }
    }

    /**
     * Prefer append-only injection into the native vertical command container.
     * Other RecyclerView/ConstraintLayout menus are left untouched rather than
     * shifting the series selector or modifying system bars to make room.
     */
    private fun injectLongPressMenuRoot(
        root: View?, dismissMenu: () -> Unit = {},
    ): Boolean {
        if (root == null || !isInLongPressMenuWindow()) return false
        if (VideoMenuCleaner.hasNativeEntrySince(gVideoPressDownAt)) return false
        val act = current() ?: return false
        if (containsVideoMenuEntry(root)) return true
        var best: LinearLayout? = null
        var bestDepth = -1
        fun find(v: View?, depth: Int) {
            if (v == null || depth > 13) return
            if (v is LinearLayout && v.orientation == LinearLayout.VERTICAL &&
                isNativeVideoMenuPanel(v) && depth > bestDepth) {
                best = v
                bestDepth = depth
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) find(v.getChildAt(i), depth + 1)
            }
        }
        find(root, 0)
        val menu = best ?: return false
        if (containsVideoMenuEntry(menu)) return true
        synchronized(gVideoMenuInjected) {
            if (gVideoMenuInjected.containsKey(menu)) return true
            gVideoMenuInjected[menu] = true
        }
        return try {
            val row = createLongPressSettingsRow(act, menu, dismissMenu)
            // Append as a native menu row; do not wrap/replace the existing children.
            menu.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 48f),
            ))
            LogUtil.info("视频长按菜单：已添加 X红果设置 | " + menu.javaClass.name)
            LogUtil.incr("videoLongPressMenuInjected")
            true
        } catch (e: Throwable) {
            synchronized(gVideoMenuInjected) { gVideoMenuInjected.remove(menu) }
            LogUtil.warn("视频长按菜单入口注入失败：" + e.message)
            false
        }
    }

    fun scheduleLongPressMenuInjection(
        preferredRoot: View? = null, dismissMenu: () -> Unit = {},
    ) {
        if (!isInLongPressMenuWindow()) return
        val audited = pkg() == TargetNames.CN_PACKAGE && VideoMenuCleaner.nativeCaptureInstalled()
        // On the audited build never scan arbitrary activity windows or create overlays.
        // Only an actual Dialog/PopupWindow root can provide a legacy vertical menu.
        if (audited && preferredRoot == null) return
        val delays = if (audited) longArrayOf(190L, 420L, 760L) else longArrayOf(0L, 70L, 190L, 420L, 760L)
        val press=gVideoPressDownAt
        val owner=gVideoLongPressOwner?.get() ?: return
        if(preferredRoot!=null) {
            if(scheduledMenuRoots[preferredRoot]==press)return
            scheduledMenuRoots[preferredRoot]=press
        } else {
            if(scheduledFallbackPress==press)return
            scheduledFallbackPress=press
        }
        val ownerRef=java.lang.ref.WeakReference(owner)
        val rootRef=java.lang.ref.WeakReference(preferredRoot)
        for(delay in delays) {
            menuTasks.postDelayed({
                val a=ownerRef.get() ?: return@postDelayed
                if(gVideoPressDownAt!=press || gVideoLongPressOwner?.get()!==a ||
                    !isInLongPressMenuWindow())return@postDelayed
                if(VideoMenuCleaner.hasNativeEntrySince(press))return@postDelayed
                val root=rootRef.get()
                if(root!=null && injectLongPressMenuRoot(root,dismissMenu))return@postDelayed
                if (audited) return@postDelayed
                for (root in collectAllWindows()) {
                    if (injectLongPressMenuRoot(root, dismissMenu)) break
                }
            }, delay)
        }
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
