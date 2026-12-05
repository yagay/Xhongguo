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
import android.widget.FrameLayout
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.InsetDrawable
import kotlin.math.abs
import com.yagay.xhongguo.LogUtil

/**
 * One native video host, one movable in-app PiP-style window. A display
 * Activity is not the owner of the decoder. Keep the original owner alive
 * only as long as the native lifecycle allows; never suppress release.
 */
internal object InAppMiniPlayer {
    val displayEnabled:Boolean get()=PlaybackRuntimeConfig.current().videoMini
    @Volatile private var ratioMode=0
    fun configureRatio(value:Int) {
        val mode=value.coerceIn(0,2)
        if(ratioMode==mode) return
        ratioMode=mode
        main.post { session?.let { layout(it);(it.source.parent as? FixedViewport)?.requestLayout() } }
    }
    data class DisplayActions(val playing: () -> Boolean, val toggle: () -> Unit,
                              val expand: () -> Unit, val close: () -> Unit,val minimize:()->Unit)
    data class Placement(val x:Float,val y:Float,val large:Boolean)
    private val main = Handler(Looper.getMainLooper())
    private const val FLOAT_TAG = "XHONGGUO_IN_APP_VIDEO_WINDOW"
    private data class Session(
        val activity: Activity, val source: View,
        val overlay: FrameLayout, val engine: Any,
        val leaseOwner:Any,
        val fixedSize:FixedHostGeometry.Size?=null,
        var display: Activity? = null,
        var x: Float = 1f, var y: Float = 0.78f, var large: Boolean = false,
        var controls: List<View> = emptyList(), var playButton: MiniIconButton? = null,
        var controlsGeneration: Int = 0, val actions: DisplayActions,
        var prev:MiniIconButton?=null,var next:MiniIconButton?=null,
        var info:android.widget.TextView?=null,
        var controlsRefresh:Runnable?=null,var controlsHide:Runnable?=null
    )
    private val displayLease=DisplayLeaseCore<Session>({it.leaseOwner},{it.engine})
    private val session get()=displayLease.active
    fun mayMount(owner:Any)=displayLease.mayPrepare(owner)
    fun placement(owner:Any):Placement?=session?.takeIf { it.leaseOwner===owner }?.let { Placement(it.x,it.y,it.large) }
    fun binding(owner:Any,engine:Any)=displayLease.binding(owner,engine)
    private fun dp(a: Activity, n: Float) = (a.resources.displayMetrics.density * n + 0.5f).toInt()
    private fun shape(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
    }
    private fun isAlive(a: Activity) = !a.isFinishing && !a.isDestroyed
    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()
    fun onPlaybackEvent(event:PlaybackEvent) {
        val shown=session ?: return
        if(shown.engine!==event.engine || event.kind !in setOf(PlaybackEventKind.PLAY,PlaybackEventKind.PAUSE))return
        main.post {
            if(session!==shown || !event.current())return@post
            updatePlayButton(shown)
            if(event.kind==PlaybackEventKind.PLAY)layout(shown)
            refreshVisibleMedia()
        }
    }
    fun onActivityClosed(activity: Activity) {
        val shown = session ?: return
        if(shown.display===activity && !shown.overlay.isAttachedToWindow)
            cancelControlsWork(shown)
    }
    private fun content(a: Activity): FrameLayout? =
        a.findViewById<View>(android.R.id.content) as? FrameLayout

    /** Only module-owned containers are transformed. The official renderer
     * receives a stable, full-size FrameLayout rather than mini-size measure specs.
     * Never reparent an official View directly or change Surface Z-order. */
    fun isMiniHost(host:View):Boolean {
        var current:View?=host
        while(current!=null) {
            if(current.tag==FLOAT_TAG)return true
            current=current.parent as? View
        }
        return false
    }
    private class FixedViewport(a:Activity,val size:FixedHostGeometry.Size):FrameLayout(a) {
        val source=FrameLayout(a).apply {
            clipChildren=true
            clipToPadding=true
        }
        init {
            clipChildren=true
            clipToPadding=true
            addView(source,LayoutParams(size.width,size.height,Gravity.TOP or Gravity.LEFT))
            // Prepare the empty module-owned host before native bind() can
            // inspect its size. Real layout continues through Android.
            source.measure(View.MeasureSpec.makeMeasureSpec(size.width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(size.height,View.MeasureSpec.EXACTLY))
            source.layout(0,0,size.width,size.height)
        }
        override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
            // Do not let the mini viewport constrain the native render host.
            source.measure(View.MeasureSpec.makeMeasureSpec(size.width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(size.height,View.MeasureSpec.EXACTLY))
            setMeasuredDimension(View.resolveSize(suggestedMinimumWidth,widthMeasureSpec),
                View.resolveSize(suggestedMinimumHeight,heightMeasureSpec))
        }
        override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int) {
            source.layout(0,0,size.width,size.height)
            val fit=FixedHostGeometry.fit(size,width,height,ratioMode==2) ?: return
            source.pivotX=0f
            source.pivotY=0f
            source.scaleX=fit.scale
            source.scaleY=fit.scale
            source.translationX=fit.x
            source.translationY=fit.y
        }
    }

    /** Same controls and layout, but the native manager owns this renderer.
     * Each Activity receives a fresh host. No renderer is dragged across a destroyed window. */
    fun mountTransferred(activity:Activity,engine:Any,leaseOwner:Any,actions:DisplayActions,
                         fixedSize:FixedHostGeometry.Size?=null,
                         placement:Placement?=null,
                         rollback:((FrameLayout)->Boolean)?=null,
                         bind: (FrameLayout) -> Boolean): Boolean {
        if(!displayEnabled || !onMain() || !isAlive(activity))return false
        if(!VideoPresentationCoordinator.videoSlotAvailable(leaseOwner,engine))return false
        val ticket=displayLease.reserve(leaseOwner,engine) ?: return false
        try {
            // Reserve first: reentrant audio-bar layout cannot claim the
            // same slot while we remove the previous presentation.
            InAppAudioBar.hideWindow()
            return mountReserved(ticket,activity,engine,leaseOwner,actions,fixedSize,placement,rollback,bind)
        } finally {
            displayLease.finish(ticket)
            if(!displayLease.occupied())InAppAudioBar.refresh()
        }
    }
    private fun mountReserved(ticket:DisplayLeaseCore.Reservation,activity:Activity,engine:Any,leaseOwner:Any,actions:DisplayActions,
                              fixedSize:FixedHostGeometry.Size?,placement:Placement?,rollback:((FrameLayout)->Boolean)?,
                              bind:(FrameLayout)->Boolean):Boolean {
        val root = content(activity) ?: return false
        val viewport=fixedSize?.let { FixedViewport(activity,it) }
        val source = viewport?.source ?: FrameLayout(activity)
        val overlay = FrameLayout(activity).apply {
            tag = FLOAT_TAG
            clipChildren = true
            clipToOutline = true
            background = shape(Color.BLACK, dp(activity, 16f).toFloat())
            elevation = dp(activity, 22f).toFloat()
            isClickable = true
        }
        val next = Session(activity,source,overlay,engine,leaseOwner,fixedSize,
            display=activity,x=placement?.x ?: 1f,y=placement?.y ?: 0.78f,large=placement?.large ?: false,actions=actions)
        var committed=false
        var nativeBindStarted=false
        fun publishCandidate() {
            if(!committed) {
                displayLease.publish(ticket,next)
                committed=true
            }
        }
        fun rollbackCandidate():Boolean {
            if(committed)return false // Native ownership already committed; do not republish or detach it.
            val restored=!nativeBindStarted || runCatching { rollback?.invoke(source)==true }.getOrDefault(false)
            if(restored) {
                cancelControlsWork(next)
                (overlay.parent as? ViewGroup)?.removeView(overlay)
            }
            else {
                // A partially bound decoder must not lose its Surface before
                // the owning adapter can restore the original native host.
                publishCandidate()
                overlay.bringToFront()
                root.post { if(session===next)layout(next) }
                LogUtil.warn("小窗回滚未确认，保留候选宿主直至原生恢复")
            }
            return false
        }
        return try {
            overlay.addView(viewport ?: source, FrameLayout.LayoutParams(-1,-1))
            addControls(next)
            root.addView(overlay, FrameLayout.LayoutParams(dp(activity,124f),dp(activity,220f),
                Gravity.BOTTOM or Gravity.RIGHT))
            nativeBindStarted=true
            if (!bind(source)) {
                rollbackCandidate()
            } else {
                publishCandidate()
                overlay.bringToFront()
                root.post { if (session === next) layout(next) }
                LogUtil.incr("seriesMiniHostAttached")
                LogUtil.info("应用内小窗显示 backend="+(if(fixedSize!=null) "fixed-viewport" else "native-transfer")+
                    " fixedSize="+fixedSize+" engine="+System.identityHashCode(engine)+" displaySlot="+VideoPresentationCoordinator.displayedState())
                true
            }
        } catch (e: Throwable) {
            LogUtil.error("剧集小窗挂载失败", e)
            rollbackCandidate()
        }
    }
    fun isShowingHost(activity:Activity,engine:Any,host:FrameLayout):Boolean =
        session?.let { it.display===activity && it.engine===engine && it.source===host && it.overlay.isShown }==true
    fun describeTransferred(engine: Any, reason: String) {
        val s = session?.takeIf { it.engine === engine } ?: return
        fun bounds(v: View): String {
            val xy = IntArray(2)
            v.getLocationOnScreen(xy)
            val rect = android.graphics.Rect()
            val visible = v.getGlobalVisibleRect(rect)
            return v.javaClass.simpleName + "@" + xy.joinToString(",") +
                " size=" + v.width + "x" + v.height + " visible=" + visible +
                " clip=" + rect.toShortString() + " z=" + v.z
        }
        val renderers = ArrayList<String>()
        fun visit(view: View,depth: Int) {
            if (depth > 8 || renderers.size >= 6) return
            if (view is android.view.SurfaceView || view is android.view.TextureView)
                renderers.add(bounds(view))
            if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i),depth+1)
        }
        runCatching {
            visit(s.source,0)
            LogUtil.info("V3 小窗布局诊断 reason=$reason overlay=" + bounds(s.overlay) +
                " host=" + bounds(s.source) + " backend="+(if(s.fixedSize!=null) "fixed-viewport" else "native-transfer")+
                " hostScale="+s.source.scaleX+"x"+s.source.scaleY+" renderers=" + renderers.joinToString(" | "))
        }.onFailure { LogUtil.warn("V3 小窗布局诊断失败 " + it.javaClass.simpleName) }
    }
    fun hasLease():Boolean=session!=null
    fun displayPhase()=displayLease.phase()
    fun displayOccupied():Boolean=displayLease.occupied()
    fun hasLease(engine:Any):Boolean=session?.engine===engine
    fun setTransferredVisible(engine:Any,leaseOwner:Any,visible:Boolean) {
        session?.takeIf { it.engine===engine && it.leaseOwner===leaseOwner }?.overlay?.visibility=
            if(visible)View.VISIBLE else View.INVISIBLE
    }
    private fun detach(old:Session) {
        cancelControlsWork(old)
        (old.overlay.parent as? ViewGroup)?.removeView(old.overlay)
    }
    fun unmountTransferred(engine:Any?,leaseOwner:Any,host:FrameLayout?=null) {
        displayLease.remove(leaseOwner,engine) { host==null || it.source===host }?.let {
            detach(it)
            if(!displayLease.occupied())InAppAudioBar.refresh()
        }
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
        // Fixed viewport uses its actual full-size clipped host aspect;
        // native-transfer uses the video's reported dimensions if available.
        val sourceSize=s.fixedSize ?: NativeVideoHostBridge.videoSize(s.engine)
        val dimensions=FixedHostGeometry.viewport(sourceSize,dp(a,if(s.large)176f else 124f),
            (root.width-dp(a,32f)).coerceAtLeast(1),(root.height-dp(a,48f)).coerceAtLeast(1),ratioMode)
        val w=dimensions.width
        val h=dimensions.height
        val b = bounds(s, root, w, h)
        val old=s.overlay.layoutParams as? FrameLayout.LayoutParams
        val left=b.left+((b.right-b.left)*s.x).toInt()
        val top=b.top+((b.bottom-b.top)*s.y).toInt()
        if(old==null || old.width!=w || old.height!=h || old.leftMargin!=left || old.topMargin!=top ||
            old.gravity!=(Gravity.TOP or Gravity.LEFT)) {
            s.overlay.layoutParams = FrameLayout.LayoutParams(w,h,Gravity.TOP or Gravity.LEFT).apply {
                leftMargin=left; topMargin=top
            }
        }
        // Mode may change without changing the viewport dimensions.
        if(old==null || old.width!=w || old.height!=h) (s.source.parent as? FixedViewport)?.requestLayout()
    }
    private enum class MiniGlyph { EXPAND, CLOSE, PLAY, PAUSE, MINIMIZE, PREVIOUS, NEXT }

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
            strokeWidth = 1.8f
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
                setColor(if (primary) 0xB3191C22.toInt() else 0x99191C22.toInt())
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
                MiniGlyph.MINIMIZE -> canvas.drawLine(5f,12f,19f,12f,paint)
                MiniGlyph.PREVIOUS,MiniGlyph.NEXT -> {
                    paint.style=Paint.Style.FILL
                    val previous=glyph==MiniGlyph.PREVIOUS
                    path.moveTo(if(previous)19f else 5f,4f)
                    path.lineTo(if(previous)7f else 17f,12f)
                    path.lineTo(if(previous)19f else 5f,20f)
                    path.close();canvas.drawPath(path,paint)
                    canvas.drawRect(if(previous)3f else 18f,4f,if(previous)6f else 21f,20f,paint)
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
    private fun updatePlayButton(s:Session,playing:Boolean=s.actions.playing()) {
        if(session!==s)return
        s.playButton?.glyph = if (playing) MiniGlyph.PAUSE else MiniGlyph.PLAY
        s.playButton?.contentDescription = if (playing) "暂停" else "播放"
    }
    private fun updateMedia(s:Session):Boolean? {
        if(session!==s || NativePlaybackSession.engine()!==s.engine)return null
        val owner=NativePlaybackSession.owner()
        val snapshot=PlaybackDisplaySnapshot.read(owner,s.engine) ?: return null
        if(session!==s || !PlaybackDisplaySnapshot.valid(snapshot.identity))return null
        updatePlayButton(s,snapshot.playing)
        val controls=snapshot.controls
        s.prev?.let { it.isEnabled=controls.previous;it.alpha=if(controls.previous)1f else .32f }
        s.next?.let { it.isEnabled=controls.next;it.alpha=if(controls.next)1f else .32f }
        val meta=snapshot.metadata
        val timeline=snapshot.timeline
        val text=listOfNotNull(meta.title,meta.episode,timeline?.let {
            PlaybackTimelineProvider.formatRange(it)
        }).joinToString("\n")
        s.info?.let { if(it.text.toString()!=text)it.text=text }
        return snapshot.playing
    }
    fun refreshVisibleMedia() {
        if(!onMain()) { main.post { refreshVisibleMedia() };return }
        val shown=session ?: return
        shown.controlsRefresh?.let { RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.MINI_DISPLAY,0L,it) }
    }
    private fun cancelControlsWork(s:Session) {
        ++s.controlsGeneration
        if(s.controlsRefresh!=null)RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.MINI_DISPLAY)
        s.controlsHide?.let { main.removeCallbacks(it) }
        s.controlsRefresh=null;s.controlsHide=null
    }
    private fun showControls(s: Session, visible: Boolean) {
        if(session!==s)return
        cancelControlsWork(s)
        val target=if(visible)View.VISIBLE else View.GONE
        s.controls.forEach { if(it.visibility!=target)it.visibility=target }
        if(!visible)return
        val generation=s.controlsGeneration
        val refresh=object:Runnable {
            override fun run() {
                if(session!==s || generation!=s.controlsGeneration)return
                var playing:Boolean?=null
                FeatureFaultGuard.run("mini-shared-media") { playing=updateMedia(s) }
                if(session===s && generation==s.controlsGeneration)
                    RuntimeWorkScheduler.displayDemand(RuntimeWorkScheduler.Route.MINI_DISPLAY,this,playing)
            }
        }
        val hide=Runnable { if(session===s && generation==s.controlsGeneration)showControls(s,false) }
        s.controlsRefresh=refresh;s.controlsHide=hide
        refresh.run()
        if(session===s && generation==s.controlsGeneration)main.postDelayed(hide,3000L)
    }
    private fun command(s:Session,action:(DisplayActions)->Unit) {
        if(session!==s || PlaybackTransport.current()!==s.engine)return
        val identity=NativePlaybackSession.identity(s.engine) ?: return
        VideoPresentationCoordinator.command(s.leaseOwner,identity) {
            if(session===s && PlaybackDisplaySnapshot.valid(identity))
                FeatureFaultGuard.run("mini-display-command") { action(s.actions) }
        }
    }
    private fun addControls(s: Session) {
        val a = s.activity
        val overlay = s.overlay
        val gesture = View(a).apply { isClickable = true; contentDescription = "点击显示控制，拖动小窗" }
        overlay.addView(gesture, FrameLayout.LayoutParams(-1, -1))
        val expand = button(a, MiniGlyph.EXPAND, "返回播放页")
        val close = button(a, MiniGlyph.CLOSE, if (displayEnabled) "关闭小窗，继续音频" else "关闭并暂停")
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
        val minimize=button(a,MiniGlyph.MINIMIZE,"缩小为迷你播放条")
        overlay.addView(minimize,FrameLayout.LayoutParams(size,size,Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val previous=button(a,MiniGlyph.PREVIOUS,"上一集")
        val next=button(a,MiniGlyph.NEXT,"下一集")
        val nav=android.widget.LinearLayout(a).apply { orientation=android.widget.LinearLayout.HORIZONTAL;gravity=Gravity.CENTER }
        // Put navigation below the central play button, rather than overlap it.
        nav.addView(previous,android.widget.LinearLayout.LayoutParams(dp(a,40f),dp(a,40f)))
        nav.addView(next,android.widget.LinearLayout.LayoutParams(dp(a,40f),dp(a,40f)))
        overlay.addView(nav,FrameLayout.LayoutParams(-1,dp(a,40f),Gravity.CENTER).apply { topMargin=dp(a,86f) })
        val info=android.widget.TextView(a).apply {
            setTextColor(Color.WHITE);textSize=10f;maxLines=3
            ellipsize=android.text.TextUtils.TruncateAt.END
            setPadding(dp(a,5f),dp(a,3f),dp(a,5f),dp(a,3f))
            setBackgroundColor(0x99191C22.toInt())
        }
        overlay.addView(info,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        s.prev=previous;s.next=next;s.info=info
        minimize.setOnClickListener {
            command(s) { it.minimize() }
        }
        previous.setOnClickListener {
            if(session!==s)return@setOnClickListener
            command(s) { EpisodeNavigator.navigate(-1,NativePlaybackSession.owner(),s.engine) }
            if(session===s)showControls(s,true)
        }
        next.setOnClickListener {
            if(session!==s)return@setOnClickListener
            command(s) { EpisodeNavigator.navigate(1,NativePlaybackSession.owner(),s.engine) }
            if(session===s)showControls(s,true)
        }
        s.controls = listOf(expand, close, play,minimize,nav,info)
        s.controls.forEach { it.visibility = View.GONE }
        expand.setOnClickListener { if(session===s)returnToVideo() }
        close.setOnClickListener {
            if(session!==s)return@setOnClickListener
            command(s) { it.close() }
        }
        play.setOnClickListener {
            if(session!==s)return@setOnClickListener
            command(s) { it.toggle() }
            // A native command may synchronously replace the display.
            if(session===s)showControls(s,true)
        }
        var downX = 0f; var downY = 0f; var baseX = 0; var baseY = 0
        var dragging = false; var lastTap = 0L
        val slop = ViewConfiguration.get(a).scaledTouchSlop
        gesture.setOnClickListener { if(session===s)showControls(s, s.controls.none { it.visibility == View.VISIBLE }) }
        gesture.setOnTouchListener { view, event ->
            if(session!==s)return@setOnTouchListener false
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

    var openHomeTab: ((Activity) -> Unit)? = null
    fun returnToPlayer(owner:Activity,display:Activity,engine:Any,drawer:Boolean=false) {
        if(owner.isFinishing || owner.isDestroyed || display.isFinishing || display.isDestroyed)return
        if(owner!==display) {
            if(owner.taskId==display.taskId)
                display.startActivity(Intent(display,owner.javaClass).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            return
        }
        if(drawer) {
            owner.onBackPressed()
            return
        }
        when(NativeBusinessResolver.page(owner,engine)) {
            NativeBusinessResolver.Page.FEED->openHomeTab?.invoke(owner)
            NativeBusinessResolver.Page.SERIES->if(PageMiniPresentation.selectedPage(owner)=="page_series_detail")
                owner.onBackPressed()
            NativeBusinessResolver.Page.UNKNOWN->Unit
        }
    }
    fun returnToVideo() {
        val s = session ?: return
        command(s) { it.expand() }
    }
}
