package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.TimelinePreferences
import java.lang.ref.WeakReference
import kotlin.math.ceil

/** Read-only time layer, optional verified native horizontal padding.
 * All transport and gestures remain in the native player. */
internal object PlayerTimelineOverlay {
    private data class Config(val enabled:Boolean=false,val home:Boolean=true,val series:Boolean=true,
        val appearance:TimelinePreferences.Appearance=TimelinePreferences.read { _,d->d },
        val hideHome:Boolean=false,val hideSeries:Boolean=false,val restoreOnPause:Boolean=false)
    @Volatile private var config=Config()
    private val main=Handler(Looper.getMainLooper())
    private var activity=WeakReference<Activity>(null)
    private var binding:Binding?=null
    private var touching=false
    private var lastTouch=0L
    private var lastReason=""
    private var lastReasonAt=0L
    private val ticker=Runnable { tick() }
    private fun tick() {
        try {
            if(!FeatureFaultGuard.available("timeline-render"))detach()
            else FeatureFaultGuard.run("timeline-render") {
                try { refresh() } catch(e:Exception) { detach();throw e }
                catch(e:LinkageError) { detach();throw e }
            }
        } finally {
            main.removeCallbacks(ticker)
            if(config.enabled && activity.get()!=null)main.postDelayed(ticker,500L)
        }
    }
    fun active()=config.enabled
    private fun report(route:String,stage:Stage,detail:String) {
        val reason=route+" "+stage+" "+detail
        val now=SystemClock.uptimeMillis()
        if(reason!=lastReason || now-lastReasonAt>=10000L) {
            lastReason=reason;lastReasonAt=now
            FeatureTrace.feature("timeline_enabled",stage,detail.take(320),route)
            LogUtil.info("播放时间: "+reason)
        }
    }
    fun configure(prefs:SharedPreferences) {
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
            detach();report("timeline.lifecycle",Stage.CONFIG,"enabled="+config.enabled+" "+config.appearance)
            if(config.enabled && activity.get()!=null)kick() else main.removeCallbacks(ticker)
        }
    }
    private fun kick(){ main.removeCallbacks(ticker);main.post(ticker) }
    fun resume(a:Activity) {
        if(NativeBusinessResolver.knownPage(a.javaClass)==NativeBusinessResolver.Page.UNKNOWN &&
            NativePlaybackSession.currentFor(a)==null)return
        if(activity.get()!==a) { detach();touching=false;activity=WeakReference(a) }
        if(config.enabled)kick()
    }
    fun leave(a:Activity?) {
        if(a!=null && activity.get()===a) { activity.clear();touching=false;main.removeCallbacks(ticker);detach() }
    }
    fun onPlaybackEvent(a:Activity?) {
        if(!config.enabled)return
        if(a!=null && a.hasWindowFocus() && NativePlaybackSession.currentFor(a)!=null && activity.get()!==a)resume(a)
        else if(activity.get()!=null)kick()
    }
    fun onUiScan(a:Activity?) {
        if(!config.enabled || a==null || !a.hasWindowFocus() || a.isDestroyed || a.isFinishing ||
            NativePlaybackSession.currentFor(a)==null)return
        if(activity.get()!==a)resume(a) else if(!main.hasCallbacks(ticker))kick()
    }
    /** Observe only, never consume or rewrite MotionEvent. Avoid padding changes mid-gesture. */
    fun observeTouch(a:Activity?,event:MotionEvent?) {
        if(!config.enabled || a!==activity.get() || event==null)return
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->{touching=true;lastTouch=SystemClock.uptimeMillis()}
            MotionEvent.ACTION_MOVE->lastTouch=SystemClock.uptimeMillis()
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{touching=false;lastTouch=SystemClock.uptimeMillis();kick()}
        }
    }
    private fun box(r:Rect)=TimelineTextPosition.Box(r.left,r.top,r.right,r.bottom)
    private fun rect(b:TimelineTextPosition.Box)=Rect(b.left,b.top,b.right,b.bottom)
    private class Binding(val root:View,val anchor:View,val engine:Any,val generation:Long,val videoId:String?,
        val width:Int,val height:Int,val drawable:TimelineTextDrawable,val listener:View.OnLayoutChangeListener) {
        var inset:NativeTimelineInset?=null
        var rejected=false
        var previous:TimelineTextPosition.Placement?=null
        var visible=false
        var lastGeometry:Rect?=null
        fun hide() { if(visible) { root.overlay.remove(drawable);visible=false };previous=null }
        fun restore() {
            val old=inset;inset=null
            if(old?.restore()==true)FeatureTrace.feature("timeline_enabled",Stage.RESTORED,"native padding restored","timeline.inset")
        }
        fun dispose() {
            runCatching { hide() };runCatching { restore() }
            root.removeOnLayoutChangeListener(listener);anchor.removeOnLayoutChangeListener(listener)
        }
    }
    private fun detach() {
        val old=binding;binding=null;old?.dispose()
        if(old!=null)FeatureTrace.feature("timeline_enabled",Stage.RESTORED,"time drawable removed","timeline.lifecycle")
    }
    private fun show(b:Binding,p:TimelineTextPosition.Placement,s:PlaybackTimelineProvider.Sample) {
        val changed=b.previous!=p
        if(changed)b.drawable.resetEvidence()
        b.previous=p
        b.drawable.bounds=rect(p.box);b.drawable.update(s)
        if(!b.visible){ b.root.overlay.add(b.drawable);b.visible=true;b.root.invalidate() }
        if(changed) {
            b.root.invalidate()
            report("timeline.layout",Stage.MATCHED,p.side+" bounds="+p.box+" window="+b.width+"x"+b.height)
        }
    }
    private fun refresh() {
        val a=activity.get() ?: run { detach();return }
        if(!config.enabled || a.isDestroyed || a.isFinishing || !a.hasWindowFocus()){detach();return}
        val engine=NativePlaybackSession.currentFor(a)
        val root=a.window.decorView
        val page=NativeBusinessResolver.page(a,engine)
        if(engine==null || NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER ||
            page==NativeBusinessResolver.Page.UNKNOWN ||
            (page==NativeBusinessResolver.Page.FEED && !config.home) ||
            (page==NativeBusinessResolver.Page.SERIES && !config.series)) {
            detach();report("timeline.data",Stage.BLOCKED,"no confirmed foreground playback page="+page);return
        }
        val s=PlaybackTimelineProvider.read(engine) ?: run { detach();report("timeline.data",Stage.BLOCKED,"duration/position unavailable");return }
        if((config.appearance.timing==1 && !s.playing) || (config.appearance.timing==2 && s.playing)) { detach();return }
        val hidden=if(page==NativeBusinessResolver.Page.FEED)config.hideHome else config.hideSeries
        if(hidden && !(config.restoreOnPause && !s.playing)){detach();return}
        val search=NativeProgressResolver.find(root)
        val anchor=search.anchor ?: run { detach();report("timeline.anchor",Stage.MISSING,search.evidence);return }
        val d=root.resources.displayMetrics.density
        val ap=config.appearance
        var old=binding
        if(old!=null && (old.root!==root || old.anchor!==anchor.view || old.engine!==engine ||
            old.generation!=s.generation || old.videoId!=s.videoId || old.width!=root.width || old.height!=root.height)) {
            detach();old=null
        }
        if(old==null) {
            val drawable=TimelineTextDrawable(d,root.resources.displayMetrics.scaledDensity,ap) {
                FeatureTrace.feature("timeline_enabled",Stage.APPLIED,"text canvas drawn page="+page+" native="+anchor.view.javaClass.name,"timeline.render")
            }
            val listener=View.OnLayoutChangeListener { _,l,t,r,b,ol,ot,or,ob->
                if(l!=ol || t!=ot || r!=or || b!=ob)kick()
            }
            old=Binding(root,anchor.view,engine,s.generation,s.videoId,root.width,root.height,drawable,listener)
            binding=old;root.addOnLayoutChangeListener(listener);anchor.view.addOnLayoutChangeListener(listener)
            report("timeline.anchor",Stage.MATCHED,"page="+page+" "+search.evidence+" window="+root.width+"x"+root.height)
        }
        val b=old
        val now=SystemClock.uptimeMillis()
        val canChange=(!touching || now-lastTouch>10000L) && now-lastTouch>250L && !anchor.view.isPressed
        val margin=ceil(ap.margin*d).toInt();val gap=ceil(ap.gap*d).toInt()
        val reach=ceil(12*d).toInt()
        val ar=anchor.bounds
        // Both pages share a compact maximum. Only the ink of digits and
        // punctuation must fit, not the unused font ascent/descent.
        val commonBand=minOf(ar.height(),ceil(10.5f*d).toInt())
        val inlineFits=b.drawable.fit(commonBand)
        if(!inlineFits) {
            report("timeline.metrics",Stage.BLOCKED,"page="+page+" band="+ar.height()+" common="+commonBand+" density="+d)
            if(!b.drawable.fit(ceil(14*d).toInt())) { b.hide();if(canChange)b.restore();return }
        } else if(b.lastGeometry!=ar) {
            report("timeline.metrics",Stage.MATCHED,"page="+page+" band="+ar.height()+" label="+b.drawable.labelHeight+" fontPx="+b.drawable.fontPixels+" density="+d)
        }
        val width=b.drawable.width(s.duration);val height=b.drawable.labelHeight
        val insets=root.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val area=TimelineTextPosition.Box(maxOf(ar.left+margin,insets?.left ?: 0),insets?.top ?: 0,
            minOf(ar.right-margin,root.width-(insets?.right ?: 0)),root.height-(insets?.bottom ?: 0))
        if(area.width<width || area.height<height){b.hide();if(canChange)b.restore();report("timeline.layout",Stage.BLOCKED,"window bounds too small");return}
        val region=Rect(ar.left,maxOf(area.top,ar.top-height-gap-reach),ar.right,minOf(area.bottom,ar.bottom+height+gap+reach))
        val obstacles=NativeProgressResolver.obstacles(root,anchor,region)+NativeProgressResolver.selectorObstacles(root,anchor,region)
        val blocked=obstacles.map { box(it.bounds) }
        if(b.lastGeometry!=null && b.lastGeometry!=ar && b.inset==null)b.rejected=false
        b.lastGeometry=Rect(ar)
        val inset=b.inset
        if(inset!=null) {
            val place=inset.reserve.placement
            val fits=area.contains(place.box) && blocked.none { it.overlaps(place.box) } && place.box.width==width && place.box.height==height
            if(inset.verified(ar) && fits) {
                if(b.previous!=place)report("timeline.inset",Stage.MATCHED,"native length/padding verified "+place.side)
                show(b,place,s);return
            }
            if(!canChange){b.hide();return}
            if(fits && inset.owns() && now-inset.started<1000L){b.hide();return}
            b.hide();b.restore();b.rejected=true
            report("timeline.inset",Stage.BLOCKED,"native geometry or collision changed; restored, using text-only fallback")
        } else if(ap.mode==0 && canChange && !b.rejected && inlineFits) {
            val track=NativeTimelineInset.track(anchor.view)
            if(anchor.view.isLayoutRequested) {
                report("timeline.inset",Stage.OBSERVED,"waiting for native layout page="+page)
                return
            }
            if(track==null) {
                b.rejected=true
                report("timeline.inset",Stage.MISSING,"native measured padding/length contract unavailable "+anchor.view.javaClass.name)
            } else {
            // Inline label can only occupy an end; an explicit center preference
            // uses the independent horizontal placement instead.
            val reserve=if(ap.horizontal in 35..65)null else TimelineTextPosition.inline(area,box(ar),width,height,margin,gap,
                ap.horizontal,maxOf((ar.width()*.55f).toInt(),ceil(120*d).toInt()),blocked)
            if(reserve!=null) {
                val created=NativeTimelineInset.start(anchor.view,ar,reserve,now)
                if(created!=null) {
                    b.hide();b.inset=created
                    report("timeline.inset",Stage.TRIGGERED,"native padding requested "+reserve.placement.side)
                    return
                }
                b.rejected=true
                report("timeline.inset",Stage.BLOCKED,"native reserve rejected "+reserve.placement.side)
            } else {
                b.rejected=true
                report("timeline.inset",Stage.BLOCKED,"no safe inline reserve page="+page+" label="+width+"x"+height+" band="+ar)
            }
            }
        }
        val place=TimelineTextPosition.resolve(area,box(ar),width,height,gap,reach,ap.horizontal,blocked,b.previous)
        if(place==null) {
            b.hide()
            report("timeline.layout",Stage.BLOCKED,"no free text position page="+page+" label="+width+"x"+height+" native="+ar+" obstacles="+obstacles.take(6).joinToString { it.type+":"+it.bounds })
            return
        }
        show(b,place,s)
    }
}
