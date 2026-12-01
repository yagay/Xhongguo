package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy

/** Owns module entry discovery/injection in native settings and video menus.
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
    private var settingsActivity=java.lang.ref.WeakReference<Activity>(null)
    fun remember(a:Activity?) { settingsActivity=java.lang.ref.WeakReference(a) }
    fun activity()=settingsActivity.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
    private val gXhongguoBtnTag="XHONGGUO_BTN_TAG"
    private val gXhongguoSettingsWrapperTag="XHONGGUO_SETTINGS_WRAPPER_TAG"
    private val kmpSettings="com.dragon.read.component.biz.impl.mine.settings.KmpSettingsActivity"
    private val composeHost="androidx.compose.ui.platform.ComposeView"
    private val nativeRows=WeakIdentityStore<Activity,WeakIdentityStore<Any,Unit>>()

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


    private fun findNativeSettingsContainer(root: View?): ViewGroup? {
        if (root !is ViewGroup) return null
        var best: ViewGroup? = null
        var bestScore = Int.MIN_VALUE
        fun walk(group: ViewGroup, depth: Int) {
            if (depth > 9) return
            val name = group.javaClass.name
            val isRecycler = name.contains("RecyclerView") || name.contains("ListView")
            val isVerticalLinear = group is LinearLayout && group.orientation == LinearLayout.VERTICAL
            if (!isRecycler && isVerticalLinear && group.childCount in 2..40) {
                var textCount = 0
                var clickableCount = 0
                for (i in 0 until group.childCount) {
                    val child = group.getChildAt(i)
                    if (child is TextView) textCount++
                    if (child.isClickable) clickableCount++
                    if (child is ViewGroup) {
                        for (j in 0 until child.childCount) if (child.getChildAt(j) is TextView) { textCount++; break }
                    }
                }
                val widthOk = group.width <= 0 || group.width >= actWidthPx(group.context) * 0.72f
                val score = textCount * 3 + clickableCount * 2 + group.childCount - depth * 2 + if (widthOk) 8 else 0
                if (textCount >= 2 && score > bestScore) {
                    best = group
                    bestScore = score
                }
            }
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                if (child is ViewGroup && !child.javaClass.name.contains("RecyclerView")) walk(child, depth + 1)
            }
        }
        walk(root, 0)
        return best
    }

    private fun actWidthPx(ctx: Context): Int = try {
        ctx.resources.displayMetrics.widthPixels
    } catch (_: Throwable) { 1080 }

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

    private fun makeNativeSettingsEntry(act: Activity, parent: ViewGroup): View {
        val p = panelPalette(act)
        val textColor = nearestSettingsTextColor(parent, p.text)
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(act, 18f), 0, dp(act, 16f), 0)
            minimumHeight = dp(act, 56f)
            tag = gXhongguoBtnTag
            isClickable = true
            isFocusable = true
            try {
                val tv = android.util.TypedValue()
                if (act.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true) && tv.resourceId != 0) {
                    setBackgroundResource(tv.resourceId)
                } else {
                    background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                }
            } catch (_: Throwable) {
                background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            }
            addView(TextView(act).apply {
                text = "模块设置"
                textSize = 15f
                setTextColor(textColor)
                includeFontPadding = false
                gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(TextView(act).apply {
                text = "›"
                textSize = 25f
                setTextColor(p.textSecondary)
                includeFontPadding = false
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(act, 30f), ViewGroup.LayoutParams.MATCH_PARENT))
            setOnClickListener { if(!act.isFinishing && !act.isDestroyed)showPanel(act) }
        }
    }

    private fun containsXhongguoEntry(root: View?): Boolean {
        if (root == null) return false
        if (root.tag == gXhongguoBtnTag) return true
        if (root is TextView) {
            val text = try { root.text?.toString()?.trim().orEmpty() } catch (_: Throwable) { "" }
            if (text == "模块设置" || text == "Xhongguo 模块设置") return true
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) if (containsXhongguoEntry(root.getChildAt(i))) return true
        return false
    }


    // --- Native video long-press menu entry ---
    // Observe the original touch handling and native popup; never consume a gesture.
    private val VIDEO_LONG_PRESS_SETTINGS_TAG = "XHONGGUO_VIDEO_MENU_SETTINGS"
    private val holdTasks=EpochTaskGroup(mainHandler)
    private val menuTasks=EpochTaskGroup(mainHandler)
    private val settingsTasks=EpochTaskGroup(mainHandler)
    private val scheduledMenuRoots=WeakIdentityStore<View,Long>()
    private var scheduledFallbackPress=-1L
    private fun resetMenuTasks() {
        holdTasks.cancel();menuTasks.cancel()
        scheduledMenuRoots.clear();scheduledFallbackPress=-1L
    }
    fun onDestroyed(a:Activity) {
        nativeRows.remove(a)
        if(gVideoLongPressOwner?.get()===a) {
            resetMenuTasks()
            gVideoLongPressOwner=null
            gVideoPressActive=false
            gVideoLongPressMenuUntil=0L
        }
        if(settingsActivity.get()===a) { settingsTasks.cancel();settingsActivity.clear() }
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

    private fun settingsFooter(act:Activity):Pair<LinearLayout,FrameLayout> {
        val wrapper=LinearLayout(act).apply {
            orientation=LinearLayout.VERTICAL
            tag=gXhongguoSettingsWrapperTag
            layoutParams=ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val stage=FrameLayout(act)
        wrapper.addView(stage,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,0,1f))
        val divider=View(act).apply {
            background=android.graphics.drawable.ColorDrawable(panelPalette(act).divider)
        }
        wrapper.addView(divider,LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(act,1f)))
        wrapper.addView(makeNativeSettingsEntry(act,wrapper),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,dp(act,56f)))
        return wrapper to stage
    }

    private fun installSettingsFooterFallback(act:Activity,content:ViewGroup):Boolean {
        if(containsXhongguoEntry(content))return true
        val oldChildren=(0 until content.childCount).map { index->
            val child=content.getChildAt(index)
            child to child.layoutParams
        }
        if(oldChildren.isEmpty())return false
        // Compose content uses the before-attach route below.
        if(oldChildren.any { NativeMetadataAccess.extendsType(it.first.javaClass,composeHost) })return false
        val (wrapper,stage)=settingsFooter(act)
        try {
            for ((child, oldLp) in oldChildren) {
                if(child.parent!==content)error("settings content changed during footer installation")
                val lp = if (oldLp is FrameLayout.LayoutParams) oldLp else FrameLayout.LayoutParams(
                    oldLp?.width ?: ViewGroup.LayoutParams.MATCH_PARENT,
                    oldLp?.height ?: ViewGroup.LayoutParams.MATCH_PARENT,
                )
                content.removeView(child)
                stage.addView(child, lp)
            }
            content.addView(wrapper)
            LogUtil.info("设置页入口已使用固定布局 footer 兜底: children=${oldChildren.size}")
            return true
        } catch (e: Throwable) {
            if(wrapper.parent===content)runCatching { content.removeView(wrapper) }
            for((index,entry) in oldChildren.withIndex())runCatching {
                val (child,params)=entry
                if(child.parent===stage)stage.removeView(child)
                if(child.parent==null)content.addView(child,index.coerceAtMost(content.childCount),params)
            }.onFailure { LogUtil.error("设置页内容恢复失败",it) }
            LogUtil.error("设置页 footer 兜底", e)
            return false
        }
    }

    private fun injectSettingsButton(act: Activity, allowFallback: Boolean = true) {
        try {
            if (act.isFinishing || !isLikelySettingsActivity(act)) return
            if(nativeRows[act]?.isNotEmpty()==true)return
            val content = act.findViewById<ViewGroup>(android.R.id.content) ?: return
            if (containsXhongguoEntry(content)) return

            val nativeContainer = findNativeSettingsContainer(content)
            if (nativeContainer != null) {
                val entry = makeNativeSettingsEntry(act, nativeContainer)
                nativeContainer.addView(entry, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(act, 56f),
                ))
                LogUtil.info("设置页入口已注入原生容器: ${nativeContainer.javaClass.name}")
                return
            }

            if (allowFallback) installSettingsFooterFallback(act, content)
        } catch (e: Exception) { LogUtil.error("设置页入口", e) }
    }

    fun installDiscoveredRows(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val binding=NativeSettingsRows.get(loader) ?: return
        val registrar=NativeHookRegistrar(module,audit)
        for((index,builder) in binding.builders.withIndex()) {
            registrar.exact(builder,"native-settings-row","xh_native_settings_row_$index") { chain->
                val original=chain.proceed()
                val owner=chain.thisObject as? Activity
                if(owner==null || original !is List<*> || Looper.myLooper()!=Looper.getMainLooper() ||
                    owner.isFinishing || owner.isDestroyed || owner.findViewById<View>(android.R.id.content)
                        ?.findViewWithTag<View>(gXhongguoBtnTag)!=null)return@exact original
                // Different native list builders may retain different rows.
                // Track all live injected models for this Activity by identity.
                val rows=nativeRows.getOrPut(owner) { WeakIdentityStore<Any,Unit>() }
                if(original.any { it!=null && rows.containsKey(it) })return@exact original
                runCatching<List<*>> {
                    val activity=WeakReference(owner)
                    var model=WeakReference<Any>(null)
                    val action=Proxy.newProxyInstance(loader,arrayOf(binding.action)) { proxy,method,args->
                        when {
                            method==binding.click -> {
                                val host=activity.get()
                                val view=args?.getOrNull(0) as? View
                                val item=model.get()
                                if(Looper.myLooper()==Looper.getMainLooper() && host!=null &&
                                    current()===host && !host.isDestroyed && !host.isFinishing &&
                                    item!=null && nativeRows[host]?.containsKey(item)==true &&
                                    args?.getOrNull(1)===item && view?.rootView===host.window.decorView)
                                    FeatureFaultGuard.run("native-settings-row-click") { showPanel(host) }
                                null
                            }
                            method.name=="hashCode" -> System.identityHashCode(proxy)
                            method.name=="equals" -> proxy===args?.getOrNull(0)
                            method.name=="toString" -> "Module settings action"
                            else -> null
                        }
                    }
                    val row=binding.row.newInstance("模块设置",action)
                    model=WeakReference(row)
                    java.util.LinkedList<Any?>().apply {
                        add(row)
                        addAll(original)
                        rows[row]=Unit
                    }
                }.onFailure { LogUtil.error("原生设置项构建失败",it) }.getOrDefault(original)
            }
        }
    }

    fun scheduleSettingsEntryInjection(act: Activity?) {
        if (!isLikelySettingsActivity(act)) return
        val a = act ?: return
        remember(a)
        settingsTasks.cancel()
        val ref=java.lang.ref.WeakReference(a)

        val attempts = arrayOf(
            150L to false,
            550L to false,
            1400L to false,
            2800L to true,
            4600L to true,
        )
        for ((delay, allowFallback) in attempts) {
            settingsTasks.postDelayed({
                val owner=ref.get() ?: return@postDelayed
                if(!owner.isFinishing && !owner.isDestroyed && current()===owner &&
                    isLikelySettingsActivity(owner))injectSettingsButton(owner,allowFallback)
            },delay)
        }
    }



    fun install(module:MainHook,classLoader:ClassLoader) {
        runCatching {
            val settingsClass=Class.forName(kmpSettings,false,classLoader)
            val setContent=settingsClass.getMethod("setContentView",View::class.java)
            require(setContent.returnType==Void.TYPE && !java.lang.reflect.Modifier.isStatic(setContent.modifiers))
            NativeHookRegistrar.install(module,setContent,"xh_kmp_settings_content",Hooker { chain->
                val host=chain.thisObject as? Activity
                val original=chain.getArg(0) as? View
                if(Looper.myLooper()!=Looper.getMainLooper() || host==null || !settingsClass.isInstance(host) ||
                    original==null || original.parent!=null || !NativeMetadataAccess.extendsType(original.javaClass,composeHost))
                    return@Hooker chain.proceed()
                var staging:FrameLayout?=null
                val replacement=runCatching {
                    val (wrapper,stage)=settingsFooter(host)
                    staging=stage
                    stage.addView(original,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
                    wrapper
                }.onFailure {
                    staging?.takeIf { original.parent===it }?.removeView(original)
                    LogUtil.error("设置页 Compose 宿主准备失败",it)
                }.getOrNull()
                if(replacement==null)chain.proceed() else chain.proceed(arrayOf(replacement))
            })
        }.onFailure { LogUtil.warn("设置页 Compose 宿主未绑定 "+it.javaClass.simpleName) }
        var settingsHookCount = 0
        for ((index, settingsClassName) in listOf(
            "com.dragon.read.component.biz.impl.mine.settings.SettingsActivity",
            "com.dragon.read.component.biz.impl.mine.settings.KmpSettingsActivity",
        ).withIndex()) {
            try {
                val c = Class.forName(settingsClassName, false, classLoader)
                NativeHookRegistrar.install(module,c.getDeclaredMethod("onCreate", android.os.Bundle::class.java),"st$index",Hooker { chain ->
                        val a = chain.thisObject as? Activity
                        remember(a)
                        val r = chain.proceed()
                        if (a != null) scheduleSettingsEntryInjection(a)
                        r
                    })
                settingsHookCount++
                LogUtil.info("  ✓ settings $settingsClassName")
            } catch (_: Throwable) {}
        }
        if (settingsHookCount == 0) LogUtil.warn("  设置页 Activity 未找到")

    }
}
