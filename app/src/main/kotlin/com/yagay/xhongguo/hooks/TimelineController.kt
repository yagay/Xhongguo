package com.yagay.xhongguo.hooks

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.view.ViewGroup
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.TimelinePreferences
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.ceil

/** Event-driven native timeline. One data timer, no recurring view-tree
 * traversal, no decor overlay, no synthetic seek or touch interception. */
internal object TimelineController {
    private data class Config(val enabled:Boolean=false,val home:Boolean=true,val series:Boolean=true,
        val appearance:TimelinePreferences.Appearance=TimelinePreferences.read { _,d->d },
        val hideHome:Boolean=false,val hideSeries:Boolean=false,val restoreOnPause:Boolean=false)
    @Volatile private var config=Config()
    private val main=Handler(Looper.getMainLooper())
    private var activity=WeakReference<Activity>(null)
    private var root=WeakReference<View>(null)
    private val nativeViews=WeakHashMap<View,Boolean>()
    private var session:TimelineSession?=null
    private var rendererHost:ViewGroup?=null
    private val renderTimeoutMs=3500L
    private var lastDiscovery=0L
    private var lastUnboundRetry=0L
    private val rejectedTypes=mutableSetOf<String>()
    private var touching=false
    private var lastTouch=0L
    private var previousData:Pair<Long,Boolean>?=null
    private var lastReport=""
    private var lastReportAt=0L
    private var lastReconcile=0L
    private val reconcileTask=Runnable { runReconcile() }
    private fun runReconcile() {
        val delay=UiWorkBudget.optionalDelay()
        if(delay>0L) { request(delay);return }
        guarded("timeline.lifecycle") {
            val started=SystemClock.uptimeMillis();lastReconcile=started
            try { reconcile() } finally {
                UiWorkBudget.finishOptional();UiWorkBudget.record("timeline",started)
            }
        }
    }
    private val dataTask=Runnable { dataTick() }
    private val global=ViewTreeObserver.OnGlobalLayoutListener { request() }
    private val attach=object:View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v:View){ request() }
        override fun onViewDetachedFromWindow(v:View) {
            nativeViews.remove(v)
            v.removeOnAttachStateChangeListener(this)
            if(session?.view===v)release("native view detached")
            request()
        }
    }
    private fun report(route:String,stage:Stage,detail:String) {
        val reason=route+" "+stage+" "+detail
        val now=SystemClock.uptimeMillis()
        if(reason!=lastReport || now-lastReportAt>=10000) {
            lastReport=reason;lastReportAt=now
            FeatureTrace.feature("timeline_enabled",stage,detail.take(320),route)
            LogUtil.info("播放时间: "+reason)
        }
    }
    private fun guarded(route:String,block:()->Unit) {
        if(!FeatureFaultGuard.available(route)) { release("isolated "+route);return }
        FeatureFaultGuard.run(route) {
            try { block() }
            catch(e:Exception) { release("module exception");throw e }
            catch(e:LinkageError) { release("module linkage error");throw e }
        }
    }
    fun active()=config.enabled
    fun configure(prefs:RuntimeSettingsValues) {
        val selected=PlayerControlPolicy.selected { prefs.getBoolean(it,false) }
        fun hidden(scope:PlayerControlPolicy.Scope)=prefs.getBoolean("progress_off",false) ||
            selected.any { it.scope==scope && it.item==PlayerControlPolicy.Item.PROGRESS }
        val next=Config(prefs.getBoolean("master_on",false) && prefs.getBoolean("timeline_enabled",true),
            prefs.getBoolean("timeline_home",true),prefs.getBoolean("timeline_series",true),
            TimelinePreferences.read { k,d->prefs.getInt(k,d) },hidden(PlayerControlPolicy.Scope.HOME),
            hidden(PlayerControlPolicy.Scope.SERIES),prefs.getBoolean("restore_controls_pause",false))
        if(next==config)return
        config=next
        main.post {
            release("settings changed")
            previousData=null
            report("timeline.lifecycle",Stage.CONFIG,"enabled="+config.enabled+" "+config.appearance)
            if(config.enabled) { request();startData() }
            else {
                clearNativeViews()
                lastDiscovery=0L
                RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.TIMELINE_DATA)
                RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.TIMELINE_RECONCILE)
            }
        }
    }
    private fun request(delay:Long=40L) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { request(delay) };return }
        if(config.enabled && activity.get()!=null && !RuntimeWorkScheduler.pending(RuntimeWorkScheduler.Route.TIMELINE_RECONCILE))
            RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.TIMELINE_RECONCILE,
                maxOf(delay,(lastReconcile+180L-SystemClock.uptimeMillis()).coerceAtLeast(0L)),reconcileTask)
    }
    private fun startData() {
        if(config.enabled && activity.get()!=null && !RuntimeWorkScheduler.pending(RuntimeWorkScheduler.Route.TIMELINE_DATA))
            RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.TIMELINE_DATA,0L,dataTask)
    }
    private fun clearNativeViews() {
        for(view in nativeViews.keys.toList())view.removeOnAttachStateChangeListener(attach)
        nativeViews.clear()
    }
    private fun detachRoot() {
        root.get()?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnGlobalLayoutListener(global)
        root.clear()
        clearNativeViews()
    }
    fun resume(a:Activity) {
        if(Looper.myLooper()!=Looper.getMainLooper()){main.post { resume(a) };return}
        if(activity.get()!==a) {
            release("activity changed");detachRoot();touching=false;previousData=null;lastDiscovery=0L;lastUnboundRetry=0L
            activity=WeakReference(a)
            val v=a.window.decorView;root=WeakReference(v)
            v.viewTreeObserver.addOnGlobalLayoutListener(global)
        }
        if(config.enabled){request();startData()}
    }
    fun leave(a:Activity?) {
        if(Looper.myLooper()!=Looper.getMainLooper()){main.post { leave(a) };return}
        if(a!=null && activity.get()===a) {
            release("activity left");detachRoot();activity.clear();touching=false;previousData=null
            RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.TIMELINE_RECONCILE)
            RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.TIMELINE_DATA)
        }
    }
    fun onPlaybackEvent(a:Activity?) {
        if(Looper.myLooper()!=Looper.getMainLooper()){main.post { onPlaybackEvent(a) };return}
        if(a!=null && a.hasWindowFocus() && NativePlaybackSession.currentFor(a)!=null && activity.get()!==a)resume(a)
        else if(config.enabled){request();startData()}
    }
    fun onUiScan(a:Activity?) {
        // Existing scheduler is an event hint; never scan the whole window on a time tick.
        if(config.enabled && a!=null && a.hasWindowFocus() && NativePlaybackSession.currentFor(a)!=null) {
            if(activity.get()!==a)resume(a) else {
                if(session==null)request()
                startData()
            }
        }
    }
    fun observeTouch(a:Activity?,event:MotionEvent?) {
        if(!config.enabled || a!==activity.get() || event==null)return
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->{touching=true;lastTouch=SystemClock.uptimeMillis()}
            MotionEvent.ACTION_MOVE->lastTouch=SystemClock.uptimeMillis()
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{touching=false;lastTouch=SystemClock.uptimeMillis();request(180)}
        }
    }
    private fun canChange(v:View):Boolean {
        val now=SystemClock.uptimeMillis()
        return (!touching || now-lastTouch>10000L) && now-lastTouch>=150L && !v.isPressed
    }
    private fun register(v:View,source:String="native callback") {
        if(Looper.myLooper()!=Looper.getMainLooper() || activity.get()==null || !config.enabled)return
        if(!NativeUiContract.isVideoSeekBar(v))return
        if(!NativeTimelineContract.supports(v)) {
            if(rejectedTypes.add(v.javaClass.name))report("timeline.anchor",Stage.BLOCKED,"unsupported native subtype "+v.javaClass.name)
            return
        }
        if(nativeViews.put(v,true)==null) {
            v.addOnAttachStateChangeListener(attach)
            report("timeline.anchor",Stage.MATCHED,source+" "+v.javaClass.name)
            request()
        }
    }
    /** Existing addView hook supplies new native instances independently of ART draw hooks. */
    fun onViewAdded(v:View) {
        if(!config.enabled || Looper.myLooper()!=Looper.getMainLooper())return
        if(NativeUiContract.isVideoSeekBar(v))guarded("timeline.anchor") { register(v,"native addView") }
    }
    private fun hidden(a:Activity,e:Any):Boolean =
        PlayerVisibilityController.resolve(a,a,e)==PlayerVisibilityPolicy.State.HIDDEN
    private fun discover(r:View) {
        val now=SystemClock.uptimeMillis()
        if(lastDiscovery!=0L && now-lastDiscovery<2500L)return
        lastDiscovery=now
        val nodes=(UiTraversalEngine.current() ?: UiTraversalEngine()).walk(r,5000) { it.isShown && it.alpha>.05f }
        var matched=0
        for(v in nodes)if(NativeUiContract.isVideoSeekBar(v)) { matched++;register(v,"bounded lifecycle discovery") }
        val seen=nodes.size
        report("timeline.anchor",Stage.OBSERVED,"lifecycle discovery visited="+seen+" native="+matched+" registered="+nativeViews.size)
    }
    fun onMeasured(v:View) {
        // onMeasure may run before the view is attached. Record actual native
        // instances without reading or writing host geometry here.
        if(!config.enabled)return
        guarded("timeline.measure") {
            register(v)
            val s=session
            if(s?.view===v && s.state!=TimelineSession.State.BLOCKED)request()
        }
    }
    fun onNativeDraw(v:View) {
        if(!config.enabled)return
        if(!nativeViews.containsKey(v))guarded("timeline.anchor") { register(v,"native draw callback") }
    }
    /** Render above the native seek child, in its immediate parent overlay.
     * The host draws independently of the seek View's display list and padding.
     * No child is added to layout or input dispatch. The plan remains view-local. */
    private fun installRenderer(s:TimelineSession):Boolean {
        if(s.drawable!=null)return true
        val v=s.view
        val host=v.parent as? ViewGroup ?: return false
        if(!host.isAttachedToWindow || host.width<=0 || host.height<=0)return false
        val layer=object:Drawable() {
            private val localClip=Rect()
            private val hostClip=Rect()
            private val canvasClip=Rect()
            private val viewLocation=IntArray(2)
            private val hostLocation=IntArray(2)
            override fun draw(canvas:Canvas) {
                guarded("timeline.render") {
                    if(session!==s || !config.enabled ||
                        (s.state!=TimelineSession.State.VERIFIED && s.state!=TimelineSession.State.ACTIVE))return@guarded
                    val a=activity.get() ?: return@guarded
                    if(v.parent!==host || !host.isAttachedToWindow || !v.isShown || !v.isAttachedToWindow ||
                        !a.hasWindowFocus() || NativePlaybackSession.currentFor(a)!==s.engine ||
                        NativePlaybackSession.generation()!=s.generation || !s.track.owns() ||
                        s.geometry?.width!=v.width || s.geometry?.height!=v.height || v.isLayoutRequested) {
                        request();return@guarded
                    }
                    val plan=s.plan ?: return@guarded
                    val box=plan.box
                    if(!v.getLocalVisibleRect(localClip) || !localClip.contains(box.left,box.top,box.right,box.bottom)) {
                        report("timeline.render",Stage.OBSERVED,"native visible clip excludes label local="+localClip.toShortString())
                        request();return@guarded
                    }
                    v.getLocationInWindow(viewLocation)
                    host.getLocationInWindow(hostLocation)
                    val dx=viewLocation[0]-hostLocation[0]
                    val dy=viewLocation[1]-hostLocation[1]
                    val target=Rect(box.left+dx,box.top+dy,box.right+dx,box.bottom+dy)
                    if(!host.getLocalVisibleRect(hostClip) || !hostClip.contains(target) ||
                        !canvas.getClipBounds(canvasClip) || !canvasClip.contains(target)) {
                        report("timeline.render",Stage.OBSERVED,"parent clip excludes label target="+target.toShortString()+
                            " hostClip="+hostClip.toShortString()+" canvasClip="+canvasClip.toShortString())
                        return@guarded
                    }
                    val save=canvas.save()
                    try {
                        canvas.translate(dx.toFloat(),dy.toFloat())
                        if(s.renderer.draw(canvas,box,s.text)) {
                            s.state=TimelineSession.State.ACTIVE
                            if(!s.effectRecorded) {
                                s.effectRecorded=true
                                report("timeline.render",Stage.APPLIED,"parent overlay draw issued page="+s.page+
                                    " host="+host.javaClass.name+" target="+target.toShortString()+
                                    " clip="+canvasClip.toShortString()+" text="+s.text)
                            }
                        }else report("timeline.render",Stage.OBSERVED,"renderer rejected text="+s.text+" box="+box)
                    }finally { canvas.restoreToCount(save) }
                }
            }
            override fun setAlpha(alpha:Int){}
            override fun setColorFilter(colorFilter:ColorFilter?){}
            @Deprecated("Deprecated in Android") override fun getOpacity()=PixelFormat.TRANSLUCENT
        }
        layer.setBounds(0,0,host.width,host.height)
        host.overlay.add(layer)
        rendererHost=host;s.drawable=layer
        host.postInvalidateOnAnimation()
        report("timeline.render",Stage.TRIGGERED,"parent overlay installed host="+host.javaClass.name+
            " size="+host.width+"x"+host.height+" native="+v.javaClass.name)
        return true
    }
    private fun invalidateRenderer(s:TimelineSession) {
        val host=rendererHost ?: return
        val drawable=s.drawable ?: return
        if(drawable.bounds.width()!=host.width || drawable.bounds.height()!=host.height)
            drawable.setBounds(0,0,host.width,host.height)
        drawable.invalidateSelf()
        host.postInvalidateOnAnimation()
    }
    private fun removeRenderer(s:TimelineSession) {
        val host=rendererHost
        s.drawable?.let { host?.overlay?.remove(it) }
        s.drawable=null;rendererHost=null
        host?.postInvalidateOnAnimation()
    }
    private data class Visibility(val band:TimelineLayoutEngine.Box?,val reason:String)
    private fun visibility(v:View,r:View):Visibility {
        fun reject(reason:String)=Visibility(null,reason)
        if(!v.isAttachedToWindow)return reject("detached")
        if(!v.isShown)return reject("not shown")
        if(v.width<=0 || v.height<=0)return reject("empty size")
        if(v.windowVisibility!=View.VISIBLE)return reject("window hidden")
        var cursor:View?=v
        while(cursor!=null && cursor!==r) {
            if(cursor.alpha<=.05f)return reject("alpha hidden")
            if(cursor.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")return reject("mini player")
            cursor=cursor.parent as? View
        }
        if(cursor!==r)return reject("different window")
        if(r.alpha<=.05f)return reject("root alpha hidden")
        val local=Rect()
        if(!v.getLocalVisibleRect(local))return reject("no visible rect")
        val d=r.resources.displayMetrics.density
        if(v.width<maxOf(r.width*.35f,120*d) || v.height>80*d)return reject("not seek band size "+v.width+"x"+v.height)
        val clip=TimelineLayoutEngine.Box(local.left,local.top,local.right,local.bottom)
        val band=TimelineLayoutEngine.usableBand(v.width,v.height,clip,ceil(6*d).toInt())
            ?:return reject("visible band too small local="+local.toShortString())
        return Visibility(band,"visible local="+local.toShortString()+" measured="+v.width+"x"+v.height)
    }
    private data class Candidate(val view:View,val band:TimelineLayoutEngine.Box)
    private fun candidates(r:View):List<Candidate> {
        val visible=nativeViews.keys.toList().mapNotNull { v->
            if(!NativeTimelineContract.supports(v))return@mapNotNull null
            val result=visibility(v,r)
            result.band?.let { Candidate(v,it) }
        }
        // If an SDK wrapper contains another eligible seek view, retain the
        // actual innermost control. Independent visible siblings stay ambiguous.
        fun within(v:View,ancestor:View):Boolean {
            var p=v.parent as? View
            while(p!=null){if(p===ancestor)return true;p=p.parent as? View}
            return false
        }
        return visible.filter { a->visible.none { b->a!==b && within(b.view,a.view) } }
    }
    private fun page(a:Activity,engine:Any):NativeBusinessResolver.Page {
        val p=NativeBusinessResolver.page(a,engine)
        if(p!=NativeBusinessResolver.Page.UNKNOWN)return p
        // The session owner must already have been confirmed by currentFor.
        if(NativeMetadataAccess.extendsType(a.javaClass,
            "com.dragon.read.component.shortvideo.impl.albumdetail.VideoAlbumDetailActivity"))return NativeBusinessResolver.Page.SERIES
        return p
    }
    private fun eligible(p:NativeBusinessResolver.Page,s:PlaybackTimelineProvider.Sample):Boolean {
        if(p==NativeBusinessResolver.Page.UNKNOWN || NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER)return false
        val home=p==NativeBusinessResolver.Page.FEED
        if(if(home)!config.home else !config.series)return false
        if((if(home)config.hideHome else config.hideSeries) && !(config.restoreOnPause && !s.playing))return false
        return !(config.appearance.timing==1 && !s.playing || config.appearance.timing==2 && s.playing)
    }
    private fun release(reason:String) {
        val s=session ?: return
        session=null
        runCatching { removeRenderer(s) }
        val restored=runCatching { s.track.restore() }.getOrDefault(false)
        s.state=TimelineSession.State.RESTORED
        s.view.invalidate()
        report("timeline.restore",Stage.RESTORED,reason+" ownedPaddingRestored="+restored)
    }
    private fun block(s:TimelineSession,reason:String) {
        removeRenderer(s)
        val restored=s.track.restore()
        s.plan=null;s.state=TimelineSession.State.BLOCKED;s.effectRecorded=false
        s.view.invalidate()
        report("timeline.layout",Stage.BLOCKED,reason+" restored="+restored)
    }
    private fun dataTick() {
        try {
            if(!config.enabled)return
            guarded("timeline.data") {
                val a=activity.get() ?: return@guarded
                val e=NativePlaybackSession.currentFor(a)
                if(UiWorkBudget.optionalDelay()>0L)return@guarded
                if(e!=null && hidden(a,e)) { if(session!=null)release("player page hidden");previousData=null;return@guarded }
                val sample=e?.let { PlaybackDisplaySnapshot.timeline(it) }
                val data=sample?.takeIf { a.hasWindowFocus() }?.let { it.generation to it.playing }
                val s=session
                if(data!=previousData) { previousData=data;request() }
                if(!a.hasWindowFocus() || e==null || sample==null) {
                    if(s!=null)release("foreground data unavailable")
                    previousData=null
                    return@guarded
                }
                if(s==null && SystemClock.uptimeMillis()-lastUnboundRetry>=2000L) {
                    lastUnboundRetry=SystemClock.uptimeMillis()
                    request()
                }
                if(s!=null) {
                    if(!s.matches(e,sample,s.page) || !eligible(s.page,sample) ||
                        s.geometry?.durationDigits!=PlaybackTimelineProvider.format(sample.duration).length)request()
                    else {
                        val text=s.renderer.text(sample)
                        val textChanged=s.text!=text
                        if(textChanged)s.text=text
                        // Also refresh a verified/active overlay after transient native
                        // layout or display-list changes, even within the same second.
                        if(textChanged && (s.state==TimelineSession.State.VERIFIED ||
                            s.state==TimelineSession.State.ACTIVE))invalidateRenderer(s)
                        if(s.state==TimelineSession.State.VERIFIED &&
                            SystemClock.uptimeMillis()-s.requestedAt>=renderTimeoutMs)request()
                        if(s.state==TimelineSession.State.PREPARING &&
                            SystemClock.uptimeMillis()-s.requestedAt>=1000)request()
                    }
                }
            }
        }finally {
            val a=activity.get()
            if(config.enabled && a!=null && !a.isDestroyed && !a.isFinishing &&
                NativePlaybackSession.currentFor(a)!=null) {
                val delay=if(a.hasWindowFocus() && session!=null && previousData?.second==true)500L else 1200L
                RuntimeWorkScheduler.display(RuntimeWorkScheduler.Route.TIMELINE_DATA,delay,dataTask)
            }
        }
    }
    private fun reconcile() {
        val a=activity.get() ?: run { release("no activity");return }
        val r=root.get() ?: run { release("no root");return }
        if(!config.enabled || a.isDestroyed || a.isFinishing || !a.hasWindowFocus()) { release("not foreground");return }
        // A missing owner between release and the next play is transient.
        // Do not restore padding and remeasure during a pager animation.
        if(UiWorkBudget.busy()) { request(UiWorkBudget.delay());return }
        val engine=NativePlaybackSession.currentFor(a) ?: run { release("no playback owner");report("timeline.session",Stage.BLOCKED,"no confirmed owner");return }
        if(hidden(a,engine)) { if(session!=null)release("player page hidden");return }
        val sample=PlaybackTimelineProvider.read(engine) ?: run { release("sample unavailable");report("timeline.data",Stage.BLOCKED,"duration/position unavailable");return }
        val p=page(a,engine)
        if(!eligible(p,sample)) { release("page or timing disabled");return }
        var found=candidates(r)
        if(found.isEmpty()) {
            discover(r)
            found=candidates(r)
        }
        val selected=found.singleOrNull()
        if(selected==null) {
            release("native candidate not unique")
            val evidence=nativeViews.keys.toList().sortedByDescending { it.isAttachedToWindow && it.isShown }.take(5)
                .joinToString(";") { it.javaClass.simpleName+":"+visibility(it,r).reason }
            report("timeline.session",Stage.MISSING,"page="+p+" candidates="+found.size+" registered="+nativeViews.size+" reasons="+evidence)
            return
        }
        val view=selected.view
        val band=selected.band
        var s=session
        if(s!=null && (s.view!==view || !s.matches(engine,sample,p))) {
            release("playback identity changed");s=null
        }
        if(s==null) {
            val metrics=view.resources.displayMetrics
            s=TimelineSession(view,engine,sample.generation,sample.videoId,p,
                TimelineRenderer(metrics.density,metrics.scaledDensity,config.appearance),TimelineTrackAdapter(view))
            session=s
            report("timeline.session",Stage.MATCHED,"page="+p+" "+view.javaClass.name+" "+view.width+"x"+view.height+" local="+band)
        }
        val reconciledText=s.renderer.text(sample)
        if(s.text!=reconciledText) {
            s.text=reconciledText
            invalidateRenderer(s)
        }
        val now=SystemClock.uptimeMillis()
        if(!canChange(view)) { request(180);return }
        val previous=s.geometry
        val changed=previous==null || previous.width!=view.width || previous.height!=view.height ||
            previous.durationDigits!=PlaybackTimelineProvider.format(sample.duration).length ||
            previous.direction!=view.layoutDirection || previous.clip!=band
        if(changed && previous!=null) {
            release("geometry changed");request();return
        }
        if(s.state==TimelineSession.State.BLOCKED && !changed)return
        if(previous!=null && !changed && !s.track.owns()) {
            // Host owns the newer padding. Do not continually fight its writes.
            block(s,"native padding ownership lost");return
        }
        val planned=s.plan
        if(planned!=null) {
            if(s.track.verify(planned)) {
                if(s.state==TimelineSession.State.PREPARING) {
                    s.state=TimelineSession.State.VERIFIED
                    report("timeline.track",Stage.MATCHED,"native measured length verified side="+planned.side+" reserve="+planned.reserve)
                    report("timeline.touch",Stage.OBSERVED,"native touch handler retained; no synthetic seek")
                    s.requestedAt=now
                    if(!installRenderer(s)) {
                        block(s,"parent render host unavailable")
                        return
                    }
                }else if(s.drawable!=null && view.parent!==rendererHost) {
                    release("render host changed");request();return
                }else if(s.state==TimelineSession.State.VERIFIED && now-s.requestedAt>=renderTimeoutMs) {
                    block(s,"parent overlay never issued a valid text draw")
                    return
                }else if(s.state==TimelineSession.State.VERIFIED) {
                    invalidateRenderer(s)
                }
                return
            }
            // A transient layout request after verification is not evidence of
            // failure. Retain the transaction until the actual next measure.
            if(view.isLayoutRequested && (s.state!=TimelineSession.State.PREPARING || now-s.requestedAt<1000)) {
                if(s.state==TimelineSession.State.PREPARING)request(100)
                return
            }
            if(s.state==TimelineSession.State.PREPARING && now-s.requestedAt<1000){request(100);return}
            // Only one failed adjustment per geometry. A text-only fallback
            // may use existing padding once the original layout is restored.
            removeRenderer(s)
            val restored=s.track.restore()
            s.plan=null;s.fallbackOnly=true;s.state=TimelineSession.State.RESOLVED
            report("timeline.track",Stage.BLOCKED,"native geometry did not verify; restored="+restored)
            request(100);return
        }
        if(view.isLayoutRequested){request(100);return}
        val padding=s.track.original
        val length=NativeTimelineContract.measuredLength(view)
        if(length==null || view.layoutDirection!=View.LAYOUT_DIRECTION_LTR ||
            !TimelineLayoutEngine.validTrack(view.width,padding,length)) {
            s.geometry=TimelineSession.Geometry(view.width,view.height,PlaybackTimelineProvider.format(sample.duration).length,padding,view.layoutDirection,band)
            block(s,"unverified native track geometry");return
        }
        val d=view.resources.displayMetrics.density
        s.geometry=TimelineSession.Geometry(view.width,view.height,PlaybackTimelineProvider.format(sample.duration).length,padding,view.layoutDirection,band)
        val size=s.renderer.measure(band.height,sample.duration) ?: run { block(s,"numeric ink exceeds native band");return }
        val ap=config.appearance
        val plan=TimelineLayoutEngine.plan(view.width,view.height,padding,size.width,size.height,
            ceil(6*d).toInt(),ceil(4*d).toInt(),ap.horizontal,
            maxOf(ceil(view.width*.55f).toInt(),ceil(120*d).toInt()),!s.fallbackOnly,band)
            ?:run { block(s,"no safe native end reservation; page="+p+" band="+band+" label="+size.width+"x"+size.height);return }
        if(!s.track.apply(plan)){request(100);return}
        s.plan=plan;s.requestedAt=now;s.state=TimelineSession.State.PREPARING;s.effectRecorded=false
        report("timeline.measure",Stage.MATCHED,"native="+view.width+"x"+view.height+" visible="+band+" text="+size.width+"x"+size.height+" fontPx="+size.fontPx)
        report("timeline.layout",Stage.MATCHED,"side="+plan.side+" reserve="+plan.reserve+" local="+plan.box)
        report("timeline.track",Stage.TRIGGERED,"waiting for native measure")
        request()
    }
}
