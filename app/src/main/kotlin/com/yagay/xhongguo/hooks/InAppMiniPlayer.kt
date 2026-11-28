package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.SurfaceView
import android.graphics.Rect
import android.widget.FrameLayout
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.InsetDrawable
import java.lang.ref.WeakReference
import kotlin.math.abs
import com.yagay.xhongguo.LogUtil

/**
 * One native video host, one movable in-app PiP-style window. A display
 * Activity is not the owner of the decoder. Keep the original owner alive
 * only as long as the native lifecycle allows; never suppress release.
 */
internal object InAppMiniPlayer {
    @Volatile var enabled = false // legacy view reparenting, disabled in V3
    @Volatile var displayEnabled = false
    data class DisplayActions(val playing: () -> Boolean, val toggle: () -> Unit,
                              val expand: () -> Unit, val close: () -> Unit)
    private val main = Handler(Looper.getMainLooper())
    private const val FLOAT_TAG = "XHONGGUO_IN_APP_VIDEO_WINDOW"
    private const val MAIN = "com.dragon.read.pages.main.MainFragmentActivity"
    private const val SERIES = "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"
    private data class Session(
        val activity: Activity, val source: View,
        val originalParent: ViewGroup?, val originalIndex: Int,
        val originalLayoutParams: ViewGroup.LayoutParams?,
        val overlay: FrameLayout, val engine: Any,
        val transferred: Boolean = false,
        var display: Activity? = null,
        var x: Float = 1f, var y: Float = 0.78f, var large: Boolean = false,
        var returnRequested: Boolean = false,
        var controls: List<View> = emptyList(), var playButton: MiniIconButton? = null,
        var controlsGeneration: Int = 0, val actions: DisplayActions? = null
    )
    @Volatile private var session: Session? = null
    @Volatile private var engineRef = WeakReference<Any>(null)
    @Volatile private var engineActivity = WeakReference<Activity>(null)
    @Volatile private var controllerRef = WeakReference<Any>(null)
    @Volatile private var transitionUntil = 0L
    @Volatile private var transitionPause = false
    @Volatile private var manualCommand = false

    private fun dp(a: Activity, n: Float) = (a.resources.displayMetrics.density * n + 0.5f).toInt()
    private fun shape(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }
    private fun isAlive(a: Activity) = !a.isFinishing && !a.isDestroyed
    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()
    private fun playbackState(engine: Any?): Int? =
        (NativeMetadataAccess.call(engine, "getPlaybackState") as? Number)?.toInt()

    private fun isPlaying(engine: Any?): Boolean? {
        if (engine == null || NativeMetadataAccess.call(engine, "isReleased") == true)
            return false
        val state = playbackState(engine)
        if (state == 1) return true
        if (state == 2 || state == 0) return false
        return NativeMetadataAccess.call(engine, "isPlaying") as? Boolean
    }
    private fun command(engine: Any, play: Boolean): Boolean {
        if (play && !PlaybackCoordinator.permitsAutomaticPlayback()) return false
        transitionUntil = 0
        transitionPause = false
        manualCommand = true
        return try {
            val method = engine.javaClass.methods.firstOrNull {
                it.name == (if (play) "play" else "pause") && it.parameterCount == 0
            } ?: return false
            method.invoke(engine)
            true
        } catch (e: Throwable) {
            LogUtil.warn("应用内小窗: 播放控制失败 " + e.javaClass.simpleName)
            false
        } finally { manualCommand = false }
    }

    fun rememberPlayingController(controller: Any?) {
        if (controller != null) controllerRef = WeakReference(controller)
    }

    /** Observed even when the optional system-media feature is disabled. */
    fun onEngineCommand(engine: Any?, action: String, activity: Activity?) {
        if (engine == null) return
        val shown = session
        if (shown?.transferred == true && shown.engine === engine && action in setOf("play","pause"))
            main.post { updatePlayButton(shown) }
        if (!enabled) return
        val current = session
        if (current?.transferred == true || NativeSeriesMiniBridge.ownsEngine(engine)) return
        if (action == "play") {
            if (current == null) {
                // Play can be dispatched during the Splash-to-player handoff.
                // Verify the visible owner when docking, not at play dispatch.
                engineRef = WeakReference(engine)
                engineActivity = WeakReference(activity)
                LogUtil.info("应用内小窗: 原生引擎已观察 page=" +
                    (activity?.javaClass?.simpleName ?: "none") +
                    " state=" + playbackState(engine))
            } else if (current != null && current.engine !== engine) {
                // A different decoder actually playing supersedes the mini
                // window. Ignore mere preparation; never start a second one.
                main.postDelayed({
                    if (session === current && isPlaying(engine) == true) {
                        if (isPlaying(current.engine) == true) command(current.engine, false)
                        restore()
                        if (activity != null && isAlive(activity)) {
                            engineRef = WeakReference(engine)
                            engineActivity = WeakReference(activity)
                        }
                        LogUtil.incr("inAppMiniSuperseded")
                    }
                }, 250L)
            }
        } else if (current != null && current.engine === engine) {
            if (action == "pause") {
                if (SystemClock.uptimeMillis() <= transitionUntil && !manualCommand &&
                    !SystemMediaBridge.userTransportActive()) transitionPause = true
                else transitionPause = false
                main.post { updatePlayButton(current) }
            } else if (action == "stop" || action.startsWith("release")) {
                transitionUntil = 0
                transitionPause = false
                main.post {
                    if (session === current) restore()
                }
            }
        }
        if (action.startsWith("release") && engineRef.get() === engine) {
            engineRef.clear()
            engineActivity.clear()
        }
    }

    fun canDock(activity: Activity): Boolean {
        if (!enabled || NativeSeriesMiniBridge.busy() || !onMain() || !isAlive(activity) ||
            activity.javaClass.name !in setOf(MAIN, SERIES)) return false
        val confirmed = NativePlaybackSession.engine()
        if (confirmed != null && NativePlaybackSession.currentFor(activity) !== confirmed) return false
        val shared = NativePlaybackSession.currentFor(activity) ?: SystemMediaBridge.currentMiniEngine(activity)
        val local = engineRef.get()
        val owner = engineActivity.get()
        val localAllowed = owner === activity || owner == null ||
            (owner.packageName == activity.packageName && owner.taskId == activity.taskId &&
                (owner.isDestroyed || owner.isFinishing ||
                    owner.javaClass.name !in setOf(MAIN, SERIES)))
        val engine = shared?.takeIf { isPlaying(it) == true } ?:
            local?.takeIf { localAllowed && isPlaying(it) == true }
        LogUtil.info("应用内小窗: 启动校验 page=" + activity.javaClass.simpleName +
            " shared=" + (shared != null) + " local=" + (local != null) +
            " owner=" + (owner?.javaClass?.simpleName ?: "none") +
            " localState=" + playbackState(local) + " sharedState=" + playbackState(shared) +
            " ownerAllowed=$localAllowed accepted=" + (engine != null))
        if (engine == null) return false
        engineRef = WeakReference(engine)
        engineActivity = WeakReference(activity)
        return true
    }

    private fun armTransition() {
        if (AudioFocusCoordinator.interrupted() ||
            session?.let { isPlaying(it.engine) } != true) return
        transitionUntil = SystemClock.uptimeMillis() + 1800L
        transitionPause = false
    }
    fun cancelAudioRecovery() {
        transitionUntil = 0L
        transitionPause = false
    }

    fun shouldKeepPlaying(controller: Any?): Boolean {
        if (AudioFocusCoordinator.blocksPauseProtection()) return false
        val s = session ?: return false
        if (s.transferred) return false
        if (!enabled || !isAlive(s.activity) || manualCommand ||
            SystemMediaBridge.userTransportActive() ||
            SystemClock.uptimeMillis() > transitionUntil) return false
        if (controller == null) return false
        if (controller !== s.engine) {
            if (controller !== controllerRef.get()) return false
            val boundEngine = runCatching {
                controller.javaClass.methods.firstOrNull {
                    it.name == "getVideoEngine" && it.parameterCount == 0
                }?.invoke(controller)
            }.getOrNull()
            if (boundEngine !== s.engine) return false
        }
        LogUtil.incr("inAppMiniPauseIntercept")
        return true
    }

    fun resumeAfterTabSwitch() {
        if (AudioFocusCoordinator.interrupted()) { cancelAudioRecovery(); return }
        val s = session ?: return
        // A single recovery for a recorded transition pause, never a
        // repeating play loop or resume after a deliberate manual pause.
        if (!enabled || !isAlive(s.activity) || !transitionPause ||
            SystemClock.uptimeMillis() > transitionUntil ||
            SystemMediaBridge.userTransportActive()) return
        transitionPause = false
        if (isPlaying(s.engine) == false) {
            command(s.engine, true)
            LogUtil.incr("inAppMiniResumeAttempt")
        }
        updatePlayButton(s)
    }

    fun hasWindow() = session != null
    fun activeFor(activity: Activity) = session?.let { !it.transferred && it.display === activity } == true
    fun ownerIs(activity: Activity) = session?.activity === activity

    fun hasVideoRenderer(root: View?, maxDepth: Int = 9): Boolean {
        if (root == null || maxDepth < 0) return false
        if (root is android.view.TextureView || root is android.view.SurfaceView) return true
        if (root.javaClass.name == "com.ss.android.videoshop.mediaview.LayerHostMediaLayout") return true
        if (root is ViewGroup) for (i in 0 until root.childCount)
            if (hasVideoRenderer(root.getChildAt(i), maxDepth - 1)) return true
        return false
    }

    private fun content(a: Activity): FrameLayout? =
        a.findViewById<View>(android.R.id.content) as? FrameLayout

    fun dock(activity: Activity, videoHost: View?): Boolean {
        if (!canDock(activity)) return false
        if (session != null) return activeFor(activity)
        val engine = engineRef.get() ?: return false
        val video = videoHost ?: return false
        if (!video.isShown || !video.isAttachedToWindow ||
            video.width < dp(activity, 80f) || video.height < dp(activity, 100f) ||
            !hasVideoRenderer(video)) return false
        val parent = video.parent as? ViewGroup ?: return false
        val root = content(activity) ?: return false
        if (parent === root) return false
        val index = parent.indexOfChild(video)
        val original = video.layoutParams ?: return false
        if (index < 0) return false
        val overlay = FrameLayout(activity).apply {
            tag = FLOAT_TAG
            clipChildren = true
            clipToOutline = true
            background = shape(Color.BLACK, dp(activity, 16f).toFloat())
            elevation = dp(activity, 22f).toFloat()
            isClickable = true
        }
        val current = Session(activity, video, parent, index, original, overlay, engine)
        session = current
        armTransition()
        return try {
            parent.removeView(video)
            overlay.addView(video, FrameLayout.LayoutParams(-1, -1))
            addControls(current)
            if (!attach(current, activity)) { restore(); false }
            else {
                LogUtil.incr("inAppMiniDock")
                LogUtil.info("应用内小窗: 原生播放会话已绑定")
                true
            }
        } catch (e: Throwable) {
            LogUtil.warn("应用内小窗: 挂载失败 " + e.javaClass.simpleName)
            restore()
            false
        }
    }

    /** The native renderer may retain a full-screen crop/offset or use a
     * separate SurfaceView layer. Limit all native video children to the
     * mini host; do not alter original player View properties globally. */
    private class MiniVideoHost(activity: Activity, private val engine: Any) : FrameLayout(activity) {
        init {
            setBackgroundColor(Color.BLACK)
            clipChildren = true
            clipToPadding = true
        }
        private val promoted = java.util.WeakHashMap<SurfaceView,Boolean>()
        private fun surfaceViews(view: View, out: MutableList<SurfaceView>) {
            if (view is SurfaceView) out.add(view)
            if (view is ViewGroup) for (i in 0 until view.childCount) surfaceViews(view.getChildAt(i),out)
        }
        fun updateSurfaces() {
            val surfaces = ArrayList<SurfaceView>()
            surfaceViews(this,surfaces)
            for (surface in surfaces) if (!promoted.containsKey(surface)) {
                runCatching {
                    // Prefer the normal media-overlay layer: video remains
                    // behind clickable controls but above other video surfaces.
                    surface.setZOrderMediaOverlay(true)
                    promoted[surface] = true
                    LogUtil.info("V3 小窗 Surface 层级提升 " + surface.javaClass.simpleName)
                }.onFailure { LogUtil.warn("V3 小窗 Surface 层级设置失败 " + it.javaClass.simpleName) }
            }
        }
        fun resetSurfaces() {
            for (surface in promoted.keys.toList()) runCatching { surface.setZOrderMediaOverlay(false) }
            promoted.clear()
        }
        private fun videoBounds(w: Int,h: Int): Rect {
            val vw = (NativeMetadataAccess.call(engine,"getVideoWidth") as? Number)?.toInt() ?: 0
            val vh = (NativeMetadataAccess.call(engine,"getVideoHeight") as? Number)?.toInt() ?: 0
            if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return Rect(0,0,w,h)
            val scale = minOf(w.toDouble()/vw,h.toDouble()/vh)
            val width = (vw*scale).toInt().coerceIn(1,w)
            val height = (vh*scale).toInt().coerceIn(1,h)
            return Rect((w-width)/2,(h-height)/2,(w-width)/2+width,(h-height)/2+height)
        }
        override fun onMeasure(widthMeasureSpec: Int,heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            val rect = videoBounds(measuredWidth,measuredHeight)
            for (i in 0 until childCount) getChildAt(i).measure(
                MeasureSpec.makeMeasureSpec(rect.width(),MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rect.height(),MeasureSpec.EXACTLY))
        }
        override fun onLayout(changed: Boolean,l: Int,t: Int,r: Int,b: Int) {
            val rect = videoBounds(r-l,b-t)
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == View.GONE) continue
                // Native full-screen layout margins must not offset mini video.
                child.layout(rect.left,rect.top,rect.right,rect.bottom)
            }
            updateSurfaces()
        }
        override fun onViewAdded(child: View) {
            super.onViewAdded(child)
            updateSurfaces()
        }
        override fun onDetachedFromWindow() {
            resetSurfaces()
            super.onDetachedFromWindow()
        }
    }
    fun prepareHostReturn(host: FrameLayout?) {
        (host as? MiniVideoHost)?.resetSurfaces()
    }

    /** Same controls and layout, but the native manager owns this renderer.
     * Each Activity receives a fresh host. No renderer is dragged across a destroyed window. */
    fun mountTransferred(activity: Activity, engine: Any, actions: DisplayActions? = null,
                         bind: (FrameLayout) -> Boolean): Boolean {
        if ((!displayEnabled && !enabled) || !onMain() || !isAlive(activity)) return false
        val old = session
        if (old?.transferred == true && old.display === activity && old.engine === engine &&
            old.overlay.isAttachedToWindow) return true
        if (old != null && !old.transferred) restore()
        // Place the miniature above the Activity's drawer/transition
        // container rather than within the content it translates.
        val root = activity.window.decorView as? FrameLayout ?: content(activity) ?: return false
        val source = MiniVideoHost(activity,engine)
        val overlay = FrameLayout(activity).apply {
            tag = FLOAT_TAG
            clipChildren = true
            clipToOutline = true
            background = shape(Color.BLACK, dp(activity, 16f).toFloat())
            elevation = dp(activity, 22f).toFloat()
            isClickable = true
        }
        val next = Session(activity, source, null, -1, null, overlay, engine, transferred = true,
            display = activity, x = old?.x ?: 1f, y = old?.y ?: 0.78f, large = old?.large ?: false, actions = actions)
        return try {
            overlay.addView(source, FrameLayout.LayoutParams(-1,-1))
            addControls(next)
            root.addView(overlay, FrameLayout.LayoutParams(dp(activity,124f),dp(activity,220f),
                Gravity.BOTTOM or Gravity.RIGHT))
            if (!bind(source)) {
                source.resetSurfaces()
                root.removeView(overlay)
                false
            } else {
                source.updateSurfaces()
                source.requestLayout()
                session = next
                if (old?.transferred == true) (old.overlay.parent as? ViewGroup)?.removeView(old.overlay)
                overlay.bringToFront()
                overlay.translationZ = dp(activity,48f).toFloat()
                root.post { if (session === next) layout(next) }
                LogUtil.incr("seriesMiniHostAttached")
                true
            }
        } catch (e: Throwable) {
            (overlay.parent as? ViewGroup)?.removeView(overlay)
            LogUtil.error("剧集小窗挂载失败", e)
            false
        }
    }
    fun unmountTransferred(engine: Any? = null) {
        val old = session?.takeIf { it.transferred && (engine == null || it.engine === engine) } ?: return
        session = null
        transitionUntil = 0L
        transitionPause = false
        (old.source as? MiniVideoHost)?.resetSurfaces()
        (old.overlay.parent as? ViewGroup)?.removeView(old.overlay)
    }
    private data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int)
    private fun bounds(s: Session, root: FrameLayout, w: Int, h: Int): Bounds {
        val a = s.display ?: s.activity
        val margin = dp(a, 8f)
        val inset = if (android.os.Build.VERSION.SDK_INT >= 30)
            root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            else null
        val l = margin + (inset?.left ?: 0)
        val t = margin + (inset?.top ?: 0)
        val r = (root.width - w - margin - (inset?.right ?: 0)).coerceAtLeast(l)
        val b = (root.height - h - margin - (inset?.bottom ?: 0)).coerceAtLeast(t)
        return Bounds(l, t, r, b)
    }
    private fun layout(s: Session) {
        val root = s.overlay.parent as? FrameLayout ?: return
        val a = s.display ?: return
        if (root.width <= 0 || root.height <= 0) return
        val w = dp(a, if (s.large) 176f else 124f).coerceAtMost((root.width - dp(a, 32f)).coerceAtLeast(1))
        val h = (w * 16f / 9f).toInt().coerceAtMost((root.height - dp(a, 48f)).coerceAtLeast(1))
        val b = bounds(s, root, w, h)
        s.overlay.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.TOP or Gravity.LEFT).apply {
            leftMargin = b.left + ((b.right - b.left) * s.x).toInt()
            topMargin = b.top + ((b.bottom - b.top) * s.y).toInt()
        }
    }
    private fun attach(s: Session, activity: Activity): Boolean {
        if (!isAlive(s.activity) || !isAlive(activity) ||
            activity.taskId != s.activity.taskId || activity.packageName != s.activity.packageName) return false
        val root = content(activity) ?: return false
        if (s.overlay.parent === root) { s.display = activity; return true }
        return try {
            armTransition()
            (s.overlay.parent as? ViewGroup)?.removeView(s.overlay)
            s.display = activity
            root.addView(s.overlay, FrameLayout.LayoutParams(dp(activity, 124f), dp(activity, 220f),
                Gravity.BOTTOM or Gravity.RIGHT))
            root.post { if (session === s && s.display === activity) layout(s) }
            s.overlay.bringToFront()
            LogUtil.incr("inAppMiniPageAttach")
            LogUtil.info("应用内小窗: 跟随页面 " + activity.javaClass.simpleName)
            true
        } catch (e: Throwable) {
            LogUtil.warn("应用内小窗: 跨页面挂载失败 " + e.javaClass.simpleName)
            false
        }
    }

    fun beforePageChange(activity: Activity, intent: Intent?, host: () -> View?) {
        if (!enabled || NativeSeriesMiniBridge.busy() || !onMain() || intent == null || !isAlive(activity)) return
        val target = intent.component ?: runCatching {
            intent.resolveActivity(activity.packageManager)
        }.getOrNull() ?: return
        if (target.packageName != activity.packageName ||
            target.className in setOf(MAIN, SERIES) ||
            intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0) return
        if (session == null && canDock(activity)) dock(activity, host())
        else if (activeFor(activity)) armTransition()
    }
    fun onActivityResumed(activity: Activity) {
        val s = session ?: return
        if (s.transferred) return
        if (!enabled || !isAlive(s.activity)) { restore(); return }
        if (activity.packageName != s.activity.packageName || activity.taskId != s.activity.taskId) return
        if (s.returnRequested && activity === s.activity) {
            val home = activity.javaClass.name == MAIN
            restore()
            if (home) openHomeTab?.invoke(activity)
            return
        }
        if (activity !== s.activity && activity.javaClass.name in setOf(MAIN, SERIES)) {
            // A new video page owns its own playback. Never cover it with
            // the previous session while it is creating a new decoder.
            restore()
            return
        }
        if (!attach(s, activity)) {
            restore()
            return
        }
        main.postDelayed({ if (session === s) resumeAfterTabSwitch() }, 320L)
    }
    fun onActivityClosed(activity: Activity) {
        val s = session ?: return
        if (s.transferred) {
            if (s.display === activity) unmountTransferred()
            return
        }
        if (s.activity === activity) {
            // Native owner is going away: no forced retention or release suppression.
            session = null
            transitionUntil = 0
            transitionPause = false
            (s.overlay.parent as? ViewGroup)?.removeView(s.overlay)
            LogUtil.incr("inAppMiniOwnerDestroyed")
        } else if (s.display === activity) {
            (s.overlay.parent as? ViewGroup)?.removeView(s.overlay)
            s.display = null
        }
    }
    private enum class MiniGlyph { EXPAND, CLOSE, PLAY, PAUSE }

    /** Density-independent vector controls: full touch area, compact optical
     * circle, consistent rounded strokes. No font-dependent symbol glyphs. */
    private class MiniIconButton(a: Activity, initial: MiniGlyph, description: String,
                                 primary: Boolean = false) : View(a) {
        var glyph = initial
            set(value) {
                if (field == value) return
                field = value
                invalidate()
            }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            strokeWidth = 2.0f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()
        private val glyphSize = dp(a, if (primary) 22f else 17f).toFloat()
        init {
            contentDescription = description
            isClickable = true
            isFocusable = true
            val radius = dp(a, 24f).toFloat()
            val bubble = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (primary) 0xA6191C22.toInt() else 0x88191C22.toInt())
                setStroke(dp(a, 0.5f).coerceAtLeast(1), 0x24FFFFFF)
            }
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.WHITE)
                cornerRadius = radius
            }
            val ripple = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44FFFFFF), bubble, mask)
            // Preserve 40/48dp touch targets while the visible discs are 28/36dp.
            background = InsetDrawable(ripple, dp(a, 6f))
        }
        override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val save = canvas.save()
            canvas.translate((width - glyphSize) / 2f, (height - glyphSize) / 2f)
            canvas.scale(glyphSize / 24f, glyphSize / 24f)
            paint.style = Paint.Style.STROKE
            path.reset()
            when (glyph) {
                MiniGlyph.EXPAND -> {
                    path.moveTo(14f, 4f); path.lineTo(20f, 4f); path.lineTo(20f, 10f)
                    path.moveTo(20f, 4f); path.lineTo(13f, 11f)
                    path.moveTo(10f, 20f); path.lineTo(4f, 20f); path.lineTo(4f, 14f)
                    path.moveTo(4f, 20f); path.lineTo(11f, 13f)
                    canvas.drawPath(path, paint)
                }
                MiniGlyph.CLOSE -> {
                    canvas.drawLine(6f, 6f, 18f, 18f, paint)
                    canvas.drawLine(18f, 6f, 6f, 18f, paint)
                }
                MiniGlyph.PLAY -> {
                    paint.style = Paint.Style.FILL
                    path.moveTo(8f, 5f); path.lineTo(20f, 12f); path.lineTo(8f, 19f)
                    path.close()
                    canvas.drawPath(path, paint)
                }
                MiniGlyph.PAUSE -> {
                    paint.style = Paint.Style.FILL
                    canvas.drawRoundRect(6f, 5f, 10f, 19f, 1.3f, 1.3f, paint)
                    canvas.drawRoundRect(14f, 5f, 18f, 19f, 1.3f, 1.3f, paint)
                }
            }
            canvas.restoreToCount(save)
        }
    }
    private fun button(a: Activity, glyph: MiniGlyph, description: String,
                       primary: Boolean = false): MiniIconButton =
        MiniIconButton(a, glyph, description, primary)
    private fun updatePlayButton(s: Session) {
        if (session !== s) return
        val playing = s.actions?.playing?.invoke() ?: if (s.transferred) NativeSeriesMiniBridge.playing() else isPlaying(s.engine) == true
        s.playButton?.glyph = if (playing) MiniGlyph.PAUSE else MiniGlyph.PLAY
        s.playButton?.contentDescription = if (playing) "暂停" else "播放"
    }
    private fun showControls(s: Session, visible: Boolean) {
        if (session !== s) return
        s.controls.forEach { it.visibility = if (visible) View.VISIBLE else View.GONE }
        val generation = ++s.controlsGeneration
        if (visible) {
            updatePlayButton(s)
            main.postDelayed({
                if (session === s && generation == s.controlsGeneration)
                    showControls(s, false)
            }, 3000L)
        }
    }
    private fun addControls(s: Session) {
        val a = s.activity
        val overlay = s.overlay
        val gesture = View(a).apply { isClickable = true; contentDescription = "点击显示控制，拖动小窗" }
        overlay.addView(gesture, FrameLayout.LayoutParams(-1, -1))
        val expand = button(a, MiniGlyph.EXPAND, "返回播放页")
        val close = button(a, MiniGlyph.CLOSE, if (s.transferred && displayEnabled) "关闭小窗，继续音频" else "关闭并暂停")
        val play = button(a, MiniGlyph.PAUSE, "暂停", primary = true)
        s.playButton = play
        val size = dp(a, 40f)
        overlay.addView(expand, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.LEFT).apply {
            topMargin = dp(a, 2f); leftMargin = dp(a, 2f)
        })
        overlay.addView(close, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.RIGHT).apply {
            topMargin = dp(a, 2f); rightMargin = dp(a, 2f)
        })
        overlay.addView(play, FrameLayout.LayoutParams(dp(a, 48f), dp(a, 48f), Gravity.CENTER))
        s.controls = listOf(expand, close, play)
        s.controls.forEach { it.visibility = View.GONE }
        expand.setOnClickListener { returnToVideo() }
        close.setOnClickListener {
            if (s.actions != null) s.actions.close()
            else if (s.transferred) NativeSeriesMiniBridge.dismissDisplay()
            else { command(s.engine, false); restore() }
        }
        play.setOnClickListener {
            if (s.transferred) {
                if (s.actions != null) s.actions.toggle() else NativeSeriesMiniBridge.togglePlayback()
                main.postDelayed({ updatePlayButton(s) }, 160L)
                showControls(s, true)
                return@setOnClickListener
            }
            val playRequested = isPlaying(s.engine) != true
            if (playRequested) {
                if (AudioFocusCoordinator.userPlayAllowed()) command(s.engine, true)
            } else {
                AudioFocusCoordinator.userPaused()
                command(s.engine, false)
            }
            main.postDelayed({ updatePlayButton(s) }, 160L)
            showControls(s, true)
        }
        var downX = 0f; var downY = 0f; var baseX = 0; var baseY = 0
        var dragging = false; var lastTap = 0L
        val slop = ViewConfiguration.get(a).scaledTouchSlop
        gesture.setOnClickListener { showControls(s, s.controls.none { it.visibility == View.VISIBLE }) }
        gesture.setOnTouchListener { view, event ->
            val root = overlay.parent as? FrameLayout ?: return@setOnTouchListener false
            val params = overlay.layoutParams as? FrameLayout.LayoutParams ?: return@setOnTouchListener false
            val b = bounds(s, root, overlay.width, overlay.height)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX; downY = event.rawY
                    baseX = params.leftMargin; baseY = params.topMargin
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX; val dy = event.rawY - downY
                    if (abs(dx) > slop || abs(dy) > slop) dragging = true
                    if (dragging) {
                        params.leftMargin = (baseX + dx.toInt()).coerceIn(b.left, b.right)
                        params.topMargin = (baseY + dy.toInt()).coerceIn(b.top, b.bottom)
                        params.gravity = Gravity.TOP or Gravity.LEFT
                        overlay.layoutParams = params
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) {
                        s.x = if (params.leftMargin - b.left < (b.right - b.left) / 2) 0f else 1f
                        s.y = ((params.topMargin - b.top).toFloat() / (b.bottom - b.top).coerceAtLeast(1)).coerceIn(0f, 1f)
                        layout(s)
                        lastTap = 0L
                    } else {
                        val now = SystemClock.uptimeMillis()
                        if (lastTap != 0L && now - lastTap <= ViewConfiguration.getDoubleTapTimeout()) {
                            s.large = !s.large
                            layout(s)
                            lastTap = 0L
                        } else {
                            lastTap = now
                            view.performClick()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> { dragging = false; layout(s); true }
                else -> true
            }
        }
    }

    fun restore(): Boolean {
        val old = session ?: return false
        if (old.transferred) {
            if (old.actions != null) old.actions.close() else NativeSeriesMiniBridge.hideDisplay("restore-or-disabled")
            return true
        }
        session = null
        transitionUntil = 0
        transitionPause = false
        return try {
            (old.source.parent as? ViewGroup)?.removeView(old.source)
            val parent = old.originalParent
            val params = old.originalLayoutParams
            if (isAlive(old.activity) && old.source.parent == null && parent != null && params != null) {
                parent.addView(old.source, old.originalIndex.coerceIn(0, parent.childCount), params)
                old.source.requestLayout()
            }
            (old.overlay.parent as? ViewGroup)?.removeView(old.overlay)
            LogUtil.incr("inAppMiniRestore")
            true
        } catch (e: Throwable) {
            runCatching { (old.overlay.parent as? ViewGroup)?.removeView(old.overlay) }
            LogUtil.warn("应用内小窗: 恢复原始容器失败 " + e.javaClass.simpleName)
            false
        }
    }
    var openHomeTab: ((Activity) -> Unit)? = null
    fun returnToVideo() {
        val s = session ?: return
        val display = s.display ?: return
        if (s.transferred) {
            if (s.actions != null) s.actions.expand() else NativeSeriesMiniBridge.expand(display)
            return
        }
        if (display === s.activity) {
            restore()
            if (display.javaClass.name == MAIN) openHomeTab?.invoke(display)
            return
        }
        if (!isAlive(s.activity) || display.taskId != s.activity.taskId) return
        s.returnRequested = true
        try {
            display.startActivity(Intent(display, s.activity.javaClass)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            main.postDelayed({ if (session === s) s.returnRequested = false }, 3000L)
        } catch (e: Throwable) {
            s.returnRequested = false
            LogUtil.warn("应用内小窗: 返回原页面失败 " + e.javaClass.simpleName)
        }
    }
}
