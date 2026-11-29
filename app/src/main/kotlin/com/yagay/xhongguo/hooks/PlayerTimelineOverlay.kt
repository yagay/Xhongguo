package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** Visual-only decor overlay. Does not add children, change layout or consume touches. */
internal object PlayerTimelineOverlay {
    private data class Config(val enabled: Boolean = false, val home: Boolean = true,
        val series: Boolean = true, val preview: Boolean = true, val style: Int = 0,
        val visibility: Int = 0, val font: Int = 12)
    @Volatile private var config = Config()
    private val main = Handler(Looper.getMainLooper())
    private var activity = WeakReference<Activity>(null)
    private var anchor = WeakReference<View>(null)
    private var host: ViewGroup? = null
    private var drawing: TimelineDrawable? = null
    private var sample: PlaybackTimelineProvider.Sample? = null
    private var drag: Float? = null
    private var dragGeneration = -1L
    private var dragVideo: String? = null
    private var lastEvent: Triple<Long, Long, Int>? = null
    private val ticker = Runnable { FeatureFaultGuard.run("timeline-render") { refresh() } }

    fun configure(prefs: SharedPreferences) {
        config = Config(prefs.getBoolean("master_on", false) && prefs.getBoolean("timeline_enabled", true),
            prefs.getBoolean("timeline_home", true), prefs.getBoolean("timeline_series", true),
            prefs.getBoolean("timeline_preview", true), prefs.getInt("timeline_style", 0).coerceIn(0,3),
            prefs.getInt("timeline_visibility", 0).coerceIn(0,2), prefs.getInt("timeline_font", 12).coerceIn(9,18))
        main.post { if (!config.enabled) clear() else refresh() }
    }
    fun resume(a: Activity) {
        if (activity.get() !== a) { clear(); activity = WeakReference(a) }
        if (config.enabled) main.post(ticker)
    }
    fun leave(a: Activity?) {
        if (a != null && activity.get() === a) { clear(); activity.clear() }
    }
    fun onPlaybackEvent() {
        if (config.enabled && activity.get() != null) { main.removeCallbacks(ticker); main.post(ticker) }
    }
    private fun clear() {
        main.removeCallbacks(ticker)
        detach()
        sample = null; drag = null; dragVideo = null; dragGeneration = -1L; lastEvent = null
    }
    private fun detach() {
        drawing?.let { host?.overlay?.remove(it) }
        drawing = null; host = null; anchor.clear()
    }
    private fun rect(v: View, root: View): Rect? {
        if (!v.isAttachedToWindow || !v.isShown || v.width <= 0 || v.height <= 0 ||
            v.windowVisibility != View.VISIBLE) return null
        var p: View? = v
        while (p != null) {
            if (p.alpha <= .05f || p.tag == "XHONGGUO_IN_APP_VIDEO_WINDOW") return null
            p = p.parent as? View
        }
        val local = Rect()
        if (!v.getLocalVisibleRect(local) || local.width() < v.width * .8f) return null
        val a = IntArray(2); val b = IntArray(2)
        v.getLocationOnScreen(a); root.getLocationOnScreen(b)
        local.offset(a[0]-b[0], a[1]-b[1])
        if (!local.intersect(0,0,root.width,root.height)) return null
        return local
    }
    private fun find(root: ViewGroup): View? {
        val found = ArrayList<Pair<View,Rect>>()
        fun walk(v: View) {
            if (!v.isShown || v.alpha <= .05f || v.tag == "XHONGGUO_IN_APP_VIDEO_WINDOW") return
            if (NativeUiContract.isVideoSeekBar(v)) {
                val r = rect(v,root)
                if (r != null && r.width() >= root.width * .55f && r.top >= root.height * .55f)
                    found.add(v to r)
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        val ranked = found.sortedWith(compareByDescending<Pair<View,Rect>> { it.first is SeekBar }
            .thenByDescending { it.second.width() }.thenByDescending { it.second.bottom })
        val first = ranked.firstOrNull() ?: return null
        // Nested SDK progress views are one control. Distinct visible controls are ambiguous.
        if (ranked.drop(1).any { !Rect.intersects(first.second,it.second) }) return null
        return first.first
    }
    private fun refresh() {
        main.removeCallbacks(ticker)
        val a = activity.get() ?: run { clear(); return }
        if (!config.enabled || a.isDestroyed || a.isFinishing) { clear(); return }
        try {
            val engine = NativePlaybackSession.currentFor(a)
            val page = NativeBusinessResolver.page(a, engine)
            val root = a.window.decorView as? ViewGroup
            val allowed = when(page) {
                NativeBusinessResolver.Page.FEED -> config.home
                NativeBusinessResolver.Page.SERIES -> config.series
                else -> false
            }
            if (root == null || !a.hasWindowFocus() || !allowed || engine == null ||
                NativePlaybackSession.ownership() == NativePlaybackSession.Ownership.AUDIO_MANAGER) {
                detach(); sample = null; drag = null; return
            }
            val now = PlaybackTimelineProvider.read(engine)
            if (now == null) { detach(); sample = null; drag = null; return }
            if (sample?.generation != now.generation || sample?.videoId != now.videoId) {
                drag = null; anchor.clear()
            }
            sample = now
            val bar = anchor.get()?.takeIf { host === root && rect(it,root) != null } ?: find(root)
            val bounds = bar?.let { rect(it,root) }
            if (bar == null || bounds == null) { detach(); drag = null; return }
            anchor = WeakReference(bar)
            if (host !== root || drawing == null) {
                detach()
                anchor = WeakReference(bar)
                host = root
                drawing = TimelineDrawable().also { root.overlay.add(it) }
                LogUtil.incr("timelineOverlayAttached")
            }
            drawing?.apply {
                setBounds(0,0,root.width,root.height)
                val density = root.resources.displayMetrics.density
                val scaled = root.resources.displayMetrics.scaledDensity
                update(bounds, now, density, scaled, config, drag)
            }
        } finally {
            if (config.enabled && activity.get() === a)
                main.postDelayed(ticker, if (sample?.playing == true) 500L else 1000L)
        }
    }
    fun touch(a: Activity?, ev: MotionEvent?) {
        if (!config.enabled || a == null || ev == null || activity.get() !== a) return
        val key = Triple(ev.downTime, ev.eventTime, ev.actionMasked)
        if (lastEvent == key) return
        lastEvent = key
        val root = host ?: return
        val bar = anchor.get() ?: return
        val s = sample ?: return
        val bounds = rect(bar,root) ?: return
        val screen = IntArray(2); root.getLocationOnScreen(screen)
        val x = ev.rawX-screen[0]; val y = ev.rawY-screen[1]
        val left = bounds.left + bar.paddingLeft
        val right = bounds.right - bar.paddingRight
        fun fraction() = ((x-left)/(right-left).coerceAtLeast(1)).coerceIn(0f,1f)
        when(ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drag = if (x >= bounds.left && x <= bounds.right && y >= bounds.top && y <= bounds.bottom) fraction() else null
                dragGeneration = s.generation; dragVideo = s.videoId
            }
            MotionEvent.ACTION_MOVE -> if (drag != null && dragGeneration == s.generation && dragVideo == s.videoId) drag = fraction()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> drag = null
        }
        drawing?.update(bounds,s,root.resources.displayMetrics.density,root.resources.displayMetrics.scaledDensity,config,drag)
    }

    private class TimelineDrawable : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE; typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }
        private var bar = Rect()
        private var current: PlaybackTimelineProvider.Sample? = null
        private var density = 1f
        private var cfg = Config()
        private var fraction: Float? = null
        fun update(r: Rect, s: PlaybackTimelineProvider.Sample, d: Float, scaled: Float, c: Config, f: Float?) {
            bar = Rect(r); current = s; density = d; cfg = c; fraction = f
            paint.textSize = c.font * scaled
            paint.setShadowLayer(2f*d,0f,d,Color.BLACK)
            invalidateSelf()
        }
        override fun draw(canvas: Canvas) {
            val s = current ?: return
            val f = fraction
            val duringDrag = f != null
            val visible = when(cfg.visibility) { 1 -> duringDrag; 2 -> !s.playing; else -> true }
            val preview = duringDrag && (cfg.preview || cfg.style == 3 || cfg.visibility == 1)
            if (!visible && !preview) return
            if (cfg.style == 3 && !duringDrag) return
            val now = PlaybackTimelineProvider.format(if (preview && f != null) PlaybackTimelineProvider.target(s.duration,f) else s.position)
            val total = PlaybackTimelineProvider.format(s.duration)
            val combined = "$now / $total"
            val gap = 4f*density
            val y = bar.top - gap - paint.descent()
            if (y + paint.ascent() < 0) return
            fun text(t:String,x:Float,baseline:Float,align:Paint.Align) {
                paint.textAlign = align; canvas.drawText(t,x,baseline,paint)
            }
            if (preview && f != null) {
                val half = paint.measureText(combined)/2 + gap
                if (bar.width() < half*2) return
                val x = (bar.left + f*bar.width()).coerceIn(bar.left+half,bar.right-half)
                text(combined,x,y,Paint.Align.CENTER)
            } else if (cfg.style == 1 || cfg.style == 2) {
                val leftSpace = bar.left.toFloat()
                val rightSpace = bounds.right-bar.right.toFloat()
                val sameRow = cfg.style == 2 && leftSpace >= paint.measureText(now)+gap*2 &&
                    rightSpace >= paint.measureText(total)+gap*2
                if (sameRow) {
                    val baseline=bar.exactCenterY()-(paint.ascent()+paint.descent())/2
                    text(now,bar.left-gap,baseline,Paint.Align.RIGHT)
                    text(total,bar.right+gap,baseline,Paint.Align.LEFT)
                } else {
                    text(now,bar.left+gap,y,Paint.Align.LEFT)
                    text(total,bar.right-gap,y,Paint.Align.RIGHT)
                }
            } else text(combined,bar.right-gap,y,Paint.Align.RIGHT)
        }
        override fun setAlpha(alpha: Int) { paint.alpha=alpha; invalidateSelf() }
        override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter=filter; invalidateSelf() }
        @Deprecated("Deprecated in Android") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
