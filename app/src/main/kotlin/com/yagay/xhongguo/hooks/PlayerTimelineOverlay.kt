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
import android.os.SystemClock
import android.widget.ProgressBar
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** Native progress host is reversibly transformed for inline mode; labels are visual only. */
internal object PlayerTimelineOverlay {
    private data class Config(val enabled: Boolean = false, val home: Boolean = true,
        val series: Boolean = true, val preview: Boolean = true, val style: Int = 0,
        val visibility: Int = 0, val font: Int = 12,
        val hideGlobal: Boolean = false, val hideHome: Boolean = false, val hideSeries: Boolean = false)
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
    private var lastReason = ""
    private var lastReasonAt = 0L
    private var nextDiscoveryAt = 0L
    private var inlineMutation: InlineMutation? = null
    private var inlineRow: Rect? = null
    private val ticker = Runnable { FeatureFaultGuard.run("timeline-render") { refresh() } }
    fun active() = config.enabled
    private fun report(reason:String) {
        val now = SystemClock.uptimeMillis()
        if (reason != lastReason || now-lastReasonAt >= 10000L) {
            lastReason = reason; lastReasonAt = now
            LogUtil.info("播放时间: " + reason)
        }
    }

    fun configure(prefs: SharedPreferences) {
        val old = config
        config = Config(prefs.getBoolean("master_on", false) && prefs.getBoolean("timeline_enabled", true),
            prefs.getBoolean("timeline_home", true), prefs.getBoolean("timeline_series", true),
            prefs.getBoolean("timeline_preview", true), prefs.getInt("timeline_style", 0).coerceIn(0,3),
            prefs.getInt("timeline_visibility", 0).coerceIn(0,2), prefs.getInt("timeline_font", 12).coerceIn(9,18),
            prefs.getBoolean("progress_off",false),
            prefs.getBoolean("player_controls_custom",false) && prefs.getBoolean("player_control_home_progress",false),
            prefs.getBoolean("player_controls_custom",false) && prefs.getBoolean("player_control_series_progress",false))
        if (old != config) main.post {
            report("配置 enabled=${config.enabled} home=${config.home} series=${config.series} style=${config.style} visibility=${config.visibility}")
            if (!config.enabled) clear() else refresh()
        }
    }
    fun resume(a: Activity) {
        if (NativeBusinessResolver.knownPage(a.javaClass) == NativeBusinessResolver.Page.UNKNOWN &&
            NativePlaybackSession.currentFor(a) == null) return
        if (activity.get() !== a) { clear(); activity = WeakReference(a); report("页面 " + a.javaClass.simpleName) }
        if (config.enabled) { main.removeCallbacks(ticker); main.post(ticker) }
    }
    fun leave(a: Activity?) {
        if (a != null && activity.get() === a) { clear(); activity.clear() }
    }
    fun onPlaybackEvent(a: Activity?) {
        if (!config.enabled) return
        if (a != null && a.hasWindowFocus() && NativePlaybackSession.currentFor(a) != null && activity.get() !== a) resume(a)
        if (activity.get() != null) { main.removeCallbacks(ticker); main.post(ticker) }
    }
    fun onUiScan(a:Activity?) {
        if (!config.enabled || a == null || !a.hasWindowFocus() || a.isDestroyed || a.isFinishing) return
        if (NativePlaybackSession.currentFor(a) == null) return
        if (activity.get() !== a) resume(a)
        else if (drawing == null && !main.hasCallbacks(ticker)) main.post(ticker)
    }
    private fun clear() {
        main.removeCallbacks(ticker)
        detach()
        sample = null; drag = null; dragVideo = null; dragGeneration = -1L; lastEvent = null; nextDiscoveryAt = 0L
    }
    private fun detach() {
        restoreInline()
        drawing?.let { host?.overlay?.remove(it) }
        drawing = null; host = null; anchor.clear()
        mappedFrame.clear(); mappedVideo.clear(); mappedBand.clear()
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
        if (!v.getLocalVisibleRect(local) || local.width() < v.width * .4f) return null
        val a = IntArray(2); val b = IntArray(2)
        v.getLocationOnScreen(a); root.getLocationOnScreen(b)
        local.offset(a[0]-b[0], a[1]-b[1])
        if (!local.intersect(0,0,root.width,root.height)) return null
        return local
    }
    private fun resource(v:View):String = if(v.id == View.NO_ID) "" else
        runCatching { v.resources.getResourceEntryName(v.id).lowercase(java.util.Locale.ROOT) }.getOrDefault("")
    // The observed 7.4.2.32 drag frame also contains episode controls.
    // Bind to its own progress host and video viewport, not the outer frame.
    private fun isDragFrame(v:View):Boolean {
        var c:Class<*>? = v.javaClass
        while(c != null) {
            if(c.simpleName == "ExpandSeekBarDragFrameLayout") return true
            c=c.superclass
        }
        return false
    }
    private data class ProgressHost(val video:View,val band:View)
    private var mappedFrame=WeakReference<View>(null)
    private var mappedVideo=WeakReference<View>(null)
    private var mappedBand=WeakReference<View>(null)
    private fun progressHost(frame:View):ProgressHost? {
        if(mappedFrame.get() === frame) {
            val video=mappedVideo.get()
            val band=mappedBand.get()
            if(video!=null && band!=null && video.isAttachedToWindow && band.isAttachedToWindow)
                return ProgressHost(video,band)
        }
        val videos=ArrayList<View>()
        val bands=ArrayList<View>()
        fun walk(v:View,depth:Int) {
            if(depth>6 || !v.isShown) return
            val id=resource(v)
            if(id=="i5d" && v.javaClass.simpleName=="RoundFrameLayout") videos.add(v)
            if(id=="hvk" && v is android.widget.FrameLayout &&
                (v.parent as? View)?.let { resource(it)=="i3i" }==true) bands.add(v)
            if(v is ViewGroup) for(i in 0 until v.childCount) walk(v.getChildAt(i),depth+1)
        }
        walk(frame,0)
        // IDs are observed in both pages of the diagnostic, with hierarchy and
        // geometry validation. Unknown layouts must not fall back to toolbars.
        val video=videos.singleOrNull() ?: return null
        val band=bands.singleOrNull() ?: return null
        mappedFrame=WeakReference(frame)
        mappedVideo=WeakReference(video)
        mappedBand=WeakReference(band)
        return ProgressHost(video,band)
    }
    private fun displayBounds(v:View,root:View):Rect? {
        val r=rect(v,root) ?: return null
        if(!isDragFrame(v)) return r
        val d=root.resources.displayMetrics.density
        if(r.height()<root.height*.55f || r.width()<root.width*.60f) return null
        val parts=progressHost(v) ?: return null
        val video=rect(parts.video,root) ?: return null
        val band=rect(parts.band,root) ?: return null
        val geometry=TimelineBandGeometry.resolve(video.left,video.right,video.bottom,
            band.left,band.top,band.right,band.bottom,d) ?: return null
        return Rect(geometry.left,geometry.top,geometry.right,geometry.bottom)
    }
    /** The native view retains its own rendering and dispatch. The original
     * values are restored before rediscovery and whenever the feature hides. */
    private class InlineMutation(val view:View, val scale:Float,val x:Float,val y:Float,
                                 val appliedScale:Float,val appliedX:Float,val appliedY:Float) {
        fun restore() {
            if(view.scaleX==appliedScale) view.scaleX=scale
            if(view.translationX==appliedX) view.translationX=x
            if(view.translationY==appliedY) view.translationY=y
        }
    }
    private fun restoreInline() {
        inlineMutation?.restore()
        inlineMutation=null
        inlineRow=null
    }
    private fun prepareInline(bar:View,root:ViewGroup,s:PlaybackTimelineProvider.Sample):Rect? {
        if(config.style!=2 || config.visibility==1 || (config.visibility==2 && s.playing)) return null
        val d=root.resources.displayMetrics.density
        val scaled=root.resources.displayMetrics.scaledDensity
        val parts=if(isDragFrame(bar)) progressHost(bar) ?: return null else null
        val target=if(parts!=null) parts.band.parent as? View ?: return null else bar
        val original=rect(target,root) ?: return null
        val video=parts?.let { rect(it.video,root) ?: return null }
        val band=parts?.let { rect(it.band,root) ?: return null }
        val row=if(video!=null && band!=null) {
            val r=TimelineBandGeometry.inlineBand(video.left,video.right,video.bottom,
                band.left,band.top,band.right,band.bottom,d) ?: return null
            Rect(r.left,r.top,r.right,r.bottom)
        } else Rect(original)
        val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize=config.font*scaled
            typeface=Typeface.create("sans-serif",Typeface.NORMAL)
            val h=descent()-ascent()
            if(h>row.height()-2*d) textSize*=((row.height()-2*d).coerceAtLeast(1f)/h)
        }
        if(paint.textSize<6*d) return null
        val longest=PlaybackTimelineProvider.format(s.duration)
        val label=paint.measureText(longest)
        val layout=TimelineBandGeometry.inlineLayout(row.left,row.right,label,d) ?: return null
        val scale=target.scaleX
        if(scale<=0f || target.width<=0 || original.width()<=0) return null
        // Preserve the native track's own inner padding. Transform the whole
        // verified progress host, not the full-player gesture frame.
        val factor=(layout.lineRight-layout.lineLeft).toFloat()/original.width()
        if(factor !in .35f..1f) return null
        val nextScale=scale*factor
        val oldX=target.translationX
        val oldY=target.translationY
        val centerShift=(layout.lineLeft+layout.lineRight)/2f-original.exactCenterX()
        val nextX=oldX+centerShift-(target.width/2f-target.pivotX)*(nextScale-scale)
        // Screenshot + diagnostic: the native line is at the video bottom
        // minus ~3dp. Keep the labels and line inside the verified host band.
        val nativeY=if(video!=null) video.bottom-3*d else original.exactCenterY()
        val nextY=oldY+row.exactCenterY()-nativeY
        val change=InlineMutation(target,scale,oldX,oldY,nextScale,nextX,nextY)
        inlineMutation=change
        target.scaleX=nextScale; target.translationX=nextX; target.translationY=nextY
        inlineRow=Rect(row)
        return row
    }
    private data class Candidate(val view:View,val rect:Rect,val score:Int)
    private fun find(root: ViewGroup): View? {
        val found = ArrayList<Candidate>()
        val observed = LinkedHashSet<String>()
        val dragFrames=ArrayList<Candidate>()
        val density = root.resources.displayMetrics.density
        fun walk(v: View) {
            if (!v.isShown || v.alpha <= .05f || v.tag == "XHONGGUO_IN_APP_VIDEO_WINDOW") return
            val name = v.javaClass.name
            val lower = name.lowercase(java.util.Locale.ROOT)
            val native = NativeUiContract.isVideoSeekBar(v)
            if(isDragFrame(v)) displayBounds(v,root)?.let { dragFrames.add(Candidate(v,it,it.bottom)) }
            val standard = v is SeekBar
            val videoNamespace = lower.contains("videoshop") || lower.contains("shortvideo") || lower.contains("ttvideo")
            val semantic = videoNamespace && (lower.contains("seekbar") || lower.contains("progressbar") || lower.contains("progressview") || lower.contains("slider"))
            val id = if (native || standard || semantic || (v.width >= root.width*.45f && v.height <= 64*density)) resource(v) else ""
            val named = (id.contains("seek") || id.contains("video_progress") || id.contains("play_progress") ||
                id.contains("playback_progress")) && !id.contains("loading")
            if (native || standard || semantic || named || v is ProgressBar) {
                val r = rect(v,root)
                if (observed.size < 12) observed.add(name.substringAfterLast('.') + ":" + id + ":" +
                    (r?.let { "${it.width()}x${it.height()}@${it.top}" } ?: "hidden"))
                if (r != null && r.top >= root.height*.40f && r.width() >= root.width*(if(native) .25f else .48f) &&
                    r.height() <= density*(if(native) 100f else 60f) && (native || standard || semantic || named)) {
                    val score = (if(native) 10000 else if(standard) 6000 else if(semantic) 4000 else 2000) +
                        (if(standard) 300 else 0) + (r.width()*300/root.width.coerceAtLeast(1)) +
                        (r.bottom*100/root.height.coerceAtLeast(1))
                    found.add(Candidate(v,r,score))
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        val ranked = found.sortedByDescending { it.score }
        val first = ranked.firstOrNull()
        if (first == null) {
            val frame=dragFrames.maxByOrNull { it.score }
            if(frame != null) {
                // Multiple live full-player frames can coexist during pager transition.
                if(dragFrames.any { it.view !== frame.view && !Rect.intersects(it.rect,frame.rect) }) {
                    report("拖动容器冲突: "+observed.joinToString(",")); return null
                }
                if(anchor.get() !== frame.view) {
                    val details=ArrayList<String>()
                    fun inspect(v:View,depth:Int) {
                        if(depth>3 || details.size>=24) return
                        val r=rect(v,root)
                        if(r != null && r.bottom >= root.height*.60f) details.add(v.javaClass.simpleName+":"+resource(v)+":"+r.toShortString())
                        if(v is ViewGroup) for(i in 0 until v.childCount) inspect(v.getChildAt(i),depth+1)
                    }
                    inspect(frame.view,0)
                    report("原生进度区域锚点 class="+frame.view.javaClass.name+" rect="+frame.rect+" children="+details.joinToString(","))
                }
                return frame.view
            }
            report("未找到进度条 root=${root.width}x${root.height} candidates=" + observed.joinToString(",")); return null
        }
        // Prefer the strongest native contract; overlapping children are part of the same bar.
        if (ranked.drop(1).any { first.score-it.score < 150 && !Rect.intersects(first.rect,it.rect) &&
                    kotlin.math.abs(first.rect.bottom-it.rect.bottom)>density*24 }) {
            report("进度条候选冲突: " + observed.joinToString(",")); return null
        }
        return first.view
    }
    private fun refresh() {
        main.removeCallbacks(ticker)
        restoreInline()
        val a = activity.get() ?: run { clear(); return }
        if (!config.enabled || a.isDestroyed || a.isFinishing) { clear(); return }
        try {
            val engine = NativePlaybackSession.currentFor(a)
            val page = NativeBusinessResolver.page(a, engine)
            val root = a.window.decorView as? ViewGroup
            val allowed = when(page) {
                NativeBusinessResolver.Page.FEED -> config.home && !config.hideGlobal && !config.hideHome
                NativeBusinessResolver.Page.SERIES -> config.series && !config.hideGlobal && !config.hideSeries
                else -> false
            }
            if (root == null || !root.isShown || root.windowVisibility != View.VISIBLE || !allowed || engine == null ||
                NativePlaybackSession.ownership() == NativePlaybackSession.Ownership.AUDIO_MANAGER) {
                report("等待页面 page=$page allowed=$allowed engine=${engine!=null} root=${root!=null} focus=${a.hasWindowFocus()} owner=${NativePlaybackSession.ownership()}")
                detach(); sample = null; drag = null; return
            }
            if (!a.hasWindowFocus()) { report("等待窗口焦点 page=$page"); detach(); drag=null; return }
            val now = PlaybackTimelineProvider.read(engine)
            if (now == null) { report("播放器时间不可用 generation=" + NativePlaybackSession.generation() + " id=" + (NativePlaybackSession.videoId(engine)!=null)); detach(); sample = null; drag = null; return }
            if (sample?.generation != now.generation || sample?.videoId != now.videoId) {
                drag = null; anchor.clear(); nextDiscoveryAt = 0L
            }
            sample = now
            val clock = SystemClock.uptimeMillis()
            val cached = anchor.get()?.takeIf { host === root && displayBounds(it,root) != null }
            val bar = if (cached != null && clock < nextDiscoveryAt) cached else {
                nextDiscoveryAt = clock + 2000L
                find(root)
            }
            val bounds = bar?.let { displayBounds(it,root) }
            if (bar == null || bounds == null) { detach(); drag = null; return }
            anchor = WeakReference(bar)
            if (host !== root || drawing == null) {
                detach()
                anchor = WeakReference(bar)
                host = root
                drawing = TimelineDrawable().also { root.overlay.add(it) }
                LogUtil.incr("timelineOverlayAttached")
                report("已绑定 page=$page view=${bar.javaClass.name} rect=$bounds durationMs=${now.duration} positionMs=${now.position}")
            }
            val row=prepareInline(bar,root,now)
            if(config.style==2 && config.visibility!=1 && (config.visibility!=2 || !now.playing) && row==null)
                report("同一行空间或宿主不足 page=$page rect=$bounds")
            drawing?.apply {
                setBounds(0,0,root.width,root.height)
                val density = root.resources.displayMetrics.density
                val scaled = root.resources.displayMetrics.scaledDensity
                update(row ?: bounds, now, density, scaled, config, drag, isDragFrame(bar), row!=null)
                root.invalidate()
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
        val bounds = if(config.style==2 && inlineRow!=null && !isDragFrame(bar)) rect(bar,root) ?: return
            else if(config.style==2 && inlineRow!=null) return
            else displayBounds(bar,root) ?: return
        // A fallback frame has no verified seek geometry. Never guess a target time from the entire screen.
        if (isDragFrame(bar)) return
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
        drawing?.update(inlineRow ?: bounds,s,root.resources.displayMetrics.density,root.resources.displayMetrics.scaledDensity,config,drag,false,inlineRow!=null)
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
        private var estimated = false
        private var inline = false
        fun update(r: Rect, s: PlaybackTimelineProvider.Sample, d: Float, scaled: Float, c: Config, f: Float?, fallback: Boolean, inlineReady: Boolean) {
            bar = Rect(r); current = s; density = d; cfg = c; fraction = f; estimated = fallback; inline = inlineReady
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
            val y = bar.top - gap - paint.descent() - if(estimated) 3f*density else 0f
            fun text(t:String,x:Float,baseline:Float,align:Paint.Align) {
                paint.textAlign = align; canvas.drawText(t,x,baseline,paint)
            }
            if (cfg.style == 2) {
                // No above-bar fallback: either a verified inline row exists,
                // or leave the original progress control alone.
                if(!inline) return
                val savedSize=paint.textSize
                val usable=(bar.height()-2*density).coerceAtLeast(1f)
                val h=paint.descent()-paint.ascent()
                if(h>usable) paint.textSize=savedSize*usable/h
                val baseline=bar.exactCenterY()-(paint.ascent()+paint.descent())/2
                val save=canvas.save()
                canvas.clipRect(bar)
                text(now,bar.left.toFloat(),baseline,Paint.Align.LEFT)
                text(total,bar.right.toFloat(),baseline,Paint.Align.RIGHT)
                canvas.restoreToCount(save)
                paint.textSize=savedSize
                return
            }
            if (estimated) {
                // Entire label must fit in the observed progress band above
                // the native line; never draw over the title or episode bar.
                val savedSize=paint.textSize
                val usable=bar.height().toFloat()
                val fontHeight=paint.descent()-paint.ascent()
                if(fontHeight>usable && usable>0f) paint.textSize=savedSize*usable/fontHeight
                val baseline=bar.bottom-paint.descent()
                if(paint.textSize>=6f*density && baseline+paint.ascent()>=bar.top-1f) {
                    val save=canvas.save()
                    canvas.clipRect(bar.left,bar.top,bar.right,bar.bottom)
                    if(cfg.style==1 || cfg.style==2) {
                        text(now,bar.left.toFloat(),baseline,Paint.Align.LEFT)
                        text(total,bar.right.toFloat(),baseline,Paint.Align.RIGHT)
                    } else text(combined,bar.right.toFloat(),baseline,Paint.Align.RIGHT)
                    canvas.restoreToCount(save)
                }
                paint.textSize=savedSize
                return
            }
            if (y + paint.ascent() < 0) return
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
