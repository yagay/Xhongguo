package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.SeekBar
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.TimelinePreferences

/** One lifecycle-bound inline row. Only the verified native progress host is
 * visually suppressed; unrelated gestures and playback lifecycle stay native. */
internal object PlayerTimelineOverlay {
    private data class Config(val enabled:Boolean=false,val home:Boolean=true,val series:Boolean=true,
        val appearance:TimelinePreferences.Appearance=TimelinePreferences.read { _,default->default },
        val hideHome:Boolean=false,val hideSeries:Boolean=false,
        val restoreOnPause:Boolean=false)
    @Volatile private var config=Config()
    private val main=Handler(Looper.getMainLooper())
    private var activity=WeakReference<Activity>(null)
    private var binding:Binding?=null
    private var lastReason=""
    private var lastReasonAt=0L
    private var lastScan=0L
    private val ticker=Runnable { tick() }
    private fun tick() {
        try { FeatureFaultGuard.run("timeline-render") { refresh() } }
        finally {
            main.removeCallbacks(ticker)
            if(config.enabled && activity.get()!=null) main.postDelayed(ticker,500L)
        }
    }
    fun active()=config.enabled
    private fun report(reason:String) {
        val now=SystemClock.uptimeMillis()
        if(reason!=lastReason || now-lastReasonAt>=10000L) {
            lastReason=reason; lastReasonAt=now
            LogUtil.info("播放时间: "+reason)
        }
    }
    fun configure(prefs:SharedPreferences) {
        val global=prefs.getBoolean("progress_off",false)
        val selected=PlayerControlPolicy.selected { prefs.getBoolean(it,false) }
        fun hidden(scope:PlayerControlPolicy.Scope)=global ||
            selected.any { it.scope==scope && it.item==PlayerControlPolicy.Item.PROGRESS }
        val next=Config(prefs.getBoolean("master_on",false) && prefs.getBoolean("timeline_enabled",true),
            prefs.getBoolean("timeline_home",true),prefs.getBoolean("timeline_series",true),
            TimelinePreferences.read { key,default->prefs.getInt(key,default) },
            hidden(PlayerControlPolicy.Scope.HOME),hidden(PlayerControlPolicy.Scope.SERIES),
            prefs.getBoolean("restore_controls_pause",false))
        if(next==config)return
        config=next
        main.post {
            detach()
            report("统一时间行配置 enabled=${config.enabled} appearance=${config.appearance}")
            if(config.enabled && activity.get()!=null) kick()
            else main.removeCallbacks(ticker)
        }
    }
    private fun kick() { main.removeCallbacks(ticker); main.post(ticker) }
    fun resume(a:Activity) {
        if(NativeBusinessResolver.knownPage(a.javaClass)==NativeBusinessResolver.Page.UNKNOWN &&
            NativePlaybackSession.currentFor(a)==null)return
        if(activity.get()!==a) { detach(); activity=WeakReference(a) }
        if(config.enabled)kick()
    }
    fun leave(a:Activity?) {
        if(a!=null && activity.get()===a) {
            activity.clear(); main.removeCallbacks(ticker); detach()
        }
    }
    fun onPlaybackEvent(a:Activity?) {
        if(!config.enabled)return
        if(a!=null && a.hasWindowFocus() && NativePlaybackSession.currentFor(a)!=null && activity.get()!==a) resume(a)
        else if(activity.get()!=null)kick()
    }
    fun onUiScan(a:Activity?) {
        if(!config.enabled || a==null || !a.hasWindowFocus() || a.isDestroyed || a.isFinishing)return
        if(NativePlaybackSession.currentFor(a)==null)return
        if(activity.get()!==a)resume(a)
        else if(binding==null && !main.hasCallbacks(ticker))kick()
    }
    private fun detach() {
        val old=binding
        binding=null
        old?.dispose()
        lastScan=0L
    }
    private fun resource(v:View):String=if(v.id==View.NO_ID) "" else
        runCatching { v.resources.getResourceEntryName(v.id) }.getOrDefault("")
    private fun isDragFrame(v:View):Boolean {
        var c:Class<*>?=v.javaClass
        while(c!=null) {
            if(c.simpleName=="ExpandSeekBarDragFrameLayout")return true
            c=c.superclass
        }
        return false
    }
    private fun within(v:View,ancestor:View):Boolean {
        var p:View?=v
        while(p!=null) { if(p===ancestor)return true; p=p.parent as? View }
        return false
    }
    private fun rect(v:View,root:View,ignoreAlpha:View?=null):Rect? {
        if(!v.isAttachedToWindow || !v.isShown || v.width<=0 || v.height<=0 ||
            v.windowVisibility!=View.VISIBLE || !within(v,root))return null
        var p:View?=v
        while(p!=null) {
            if((p!==ignoreAlpha && p.alpha<=.05f) || p.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")return null
            p=p.parent as? View
        }
        val local=Rect()
        if(!v.getLocalVisibleRect(local) || local.width()<v.width*.45f)return null
        val a=IntArray(2); val b=IntArray(2)
        v.getLocationOnScreen(a); root.getLocationOnScreen(b)
        local.offset(a[0]-b[0],a[1]-b[1])
        return local.takeIf { it.intersect(0,0,root.width,root.height) }
    }
    private fun descendants(v:View,depth:Int=0,action:(View)->Unit) {
        if(depth>30 || !v.isShown || v.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW" || v is NativeTimelineRow)return
        action(v)
        if(v is ViewGroup) for(i in 0 until v.childCount)descendants(v.getChildAt(i),depth+1,action)
    }
    private data class Host(val frame:View,val viewport:View,val native:View,
        val title:View?,val info:View?,val controls:View?,val toolbar:View?)
    private data class Move(val view:View,val delta:Float)
    private data class Plan(val host:Host,val row:Rect,val moves:List<Move>)
    private fun resolve(root:FrameLayout,page:NativeBusinessResolver.Page):Plan? {
        val frames=ArrayList<View>()
        descendants(root) { if(isDragFrame(it) && rect(it,root)!=null)frames.add(it) }
        val plans=ArrayList<Plan>()
        val d=root.resources.displayMetrics.density
        for(frame in frames) {
            val nodes=ArrayList<View>()
            descendants(frame) { nodes.add(it) }
            fun unique(id:String,predicate:(View)->Boolean={true})=
                nodes.filter { resource(it)==id && predicate(it) }.singleOrNull()
            val viewport=unique("i5d") { it.javaClass.simpleName=="RoundFrameLayout" } ?: continue
            val vp=rect(viewport,root) ?: continue
            if(vp.width()<root.width*.65f || vp.height()<root.height*.5f)continue
            val band=unique("hvk") { it is FrameLayout && (it.parent as? View)?.let { p->resource(p)=="i3i" }==true } ?: continue
            val native=band.parent as? View ?: continue
            val nr=rect(native,root) ?: continue
            val br=rect(band,root) ?: continue
            if(nr.height()>d*60 || nr.width()<vp.width()*.65f ||
                TimelineBandGeometry.inlineBand(vp.left,vp.right,vp.bottom,br.left,br.top,br.right,br.bottom,d)==null)continue
            val title=unique("bottom_relate_series_container")
            val info=unique("acl")
            val controls=unique("hg2")
            val toolbar=unique("hh")
            val rowHeight=(config.appearance.height*d).toInt().coerceAtLeast(1)
            val bottom=vp.bottom
            val row=Rect(vp.left,bottom-rowHeight,vp.right,bottom)
            if(row.top<=vp.top || (page==NativeBusinessResolver.Page.SERIES &&
                toolbar?.let { rect(it,root)?.top?.let { y->y<row.bottom } }==true))continue
            val host=Host(frame,viewport,native,title,info,controls,toolbar)
            val moves=ArrayList<Move>()
            fun move(v:View?,delta:Float):Boolean {
                if(v==null || delta>=-.5f)return true
                if(within(native,v) || within(viewport,v) || within(frame,v))return false
                val r=rect(v,root) ?: return false
                if(r.top+delta<vp.top || -delta>48*d)return false
                if(moves.any { within(v,it.view) || within(it.view,v) })return false
                moves.add(Move(v,delta)); return true
            }
            if(page==NativeBusinessResolver.Page.FEED && title!=null) {
                // The native title shares the old bottom band. Move the
                // title by just the extra reserved height, not its full height.
                val shift=(row.top-br.top).coerceAtMost(0).toFloat()
                if(!move(title,shift))continue
                val tr=rect(title,root)
                val ir=info?.let { rect(it,root) }
                if(tr!=null && ir!=null && ir.bottom>tr.top+shift-2*d &&
                    Rect.intersects(Rect(tr.left,tr.top,tr.right,tr.bottom),Rect(ir.left,tr.top,ir.right,tr.bottom))) {
                    if(!move(info,(tr.top+shift-2*d-ir.bottom).coerceAtMost(0f)))continue
                }
            } else {
                val ir=info?.let { rect(it,root) }
                if(ir!=null && !move(info,(row.top-2*d-ir.bottom).coerceAtMost(0f)))continue
            }
            val cr=controls?.let { rect(it,root) }
            if(cr!=null && !move(controls,(row.top-2*d-cr.bottom).coerceAtMost(0f)))continue
            plans.add(Plan(host,row,moves))
        }
        // Do not use an unverified position or another visible pager item.
        return plans.singleOrNull()
    }
    private class Shift(val view:View,val original:Float,val applied:Float) {
        fun restore() { if(view.translationY==applied)view.translationY=original }
    }
    private class Binding(val root:FrameLayout,val plan:Plan,val row:NativeTimelineRow,
        val engine:Any,val generation:Long,val videoId:String?,val shifts:List<Shift>,val oldAlpha:Float) {
        fun dispose() {
            runCatching { (row.parent as? ViewGroup)?.removeView(row) }
            shifts.asReversed().forEach { runCatching { it.restore() } }
            runCatching { if(plan.host.native.alpha==0f)plan.host.native.alpha=oldAlpha }
        }
        fun same(engine:Any,s:PlaybackTimelineProvider.Sample)=this.engine===engine &&
            generation==s.generation && videoId==s.videoId
    }
    private fun seek(engine:Any,expected:PlaybackTimelineProvider.Sample,fraction:Float):Boolean {
        val a=activity.get() ?: return false
        if(NativePlaybackSession.currentFor(a)!==engine ||
            NativePlaybackSession.generation()!=expected.generation ||
            NativePlaybackSession.videoId(engine)!=expected.videoId)return false
        return NativeTimelineRow.seek(engine,expected,fraction)
    }
    private fun mount(a:Activity,root:FrameLayout,p:Plan,engine:Any,s:PlaybackTimelineProvider.Sample) {
        if(!NativeTimelineRow.canSeek(engine)) { report("原生 seekTo 不可用，保留官方进度条");return }
        val original=p.host.native.alpha
        val shifts=p.moves.map { Shift(it.view,it.view.translationY,it.view.translationY+it.delta) }
        val row=NativeTimelineRow(a,config.appearance) { f->seek(engine,s,f) }
        row.update(s)
        val created=Binding(root,p,row,engine,s.generation,s.videoId,shifts,original)
        try {
            root.addView(row,FrameLayout.LayoutParams(p.row.width(),p.row.height(),
                android.view.Gravity.TOP or android.view.Gravity.LEFT).apply {
                leftMargin=p.row.left;topMargin=p.row.top
            })
            binding=created
            shifts.forEach { it.view.translationY=it.applied }
            p.host.native.alpha=0f
            row.bringToFront()
            LogUtil.incr("timelineInlineAttached")
            report("统一时间行已挂载 page=${NativeBusinessResolver.page(a,engine)} row=${p.row} native=${p.host.native.javaClass.name} shifts=${shifts.map { resource(it.view) }}")
        } catch(t:Throwable) { binding=null;created.dispose();throw t }
    }
    private fun refresh() {
        val a=activity.get() ?: run { detach();return }
        if(!config.enabled || a.isDestroyed || a.isFinishing || !a.hasWindowFocus()) { detach();return }
        val engine=NativePlaybackSession.currentFor(a)
        val page=NativeBusinessResolver.page(a,engine)
        val root=a.window.decorView as? FrameLayout
        if(engine==null || root==null || NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER ||
            page==NativeBusinessResolver.Page.UNKNOWN ||
            (page==NativeBusinessResolver.Page.FEED && !config.home) ||
            (page==NativeBusinessResolver.Page.SERIES && !config.series)) { detach();return }
        val s=PlaybackTimelineProvider.read(engine) ?: run { detach();return }
        if((config.appearance.timing==1 && !s.playing) ||
            (config.appearance.timing==2 && s.playing)) { detach();return }
        val hidden=if(page==NativeBusinessResolver.Page.FEED)config.hideHome else config.hideSeries
        if(hidden && !(config.restoreOnPause && !s.playing)) { detach();return }
        val old=binding
        if(old!=null) {
            val vp=rect(old.plan.host.viewport,root)
            val nr=rect(old.plan.host.native,root,old.plan.host.native)
            if(old.root===root && old.same(engine,s) && old.row.isAttachedToWindow && vp!=null && nr!=null &&
                vp.bottom==old.plan.row.bottom && vp.left==old.plan.row.left && vp.right==old.plan.row.right &&
                old.plan.host.native.alpha==0f && old.shifts.all { it.view.translationY==it.applied }) {
                old.row.update(s)
                return
            }
            detach()
        }
        val now=SystemClock.uptimeMillis()
        if(now-lastScan<350L)return
        lastScan=now
        val plan=resolve(root,page)
        if(plan==null) { report("统一时间行未找到安全原生宿主 page=$page");return }
        mount(a,root,plan,engine,s)
    }
    fun ownsTouch(a:Activity?,event:MotionEvent?):Boolean {
        val b=binding ?: return false
        if(a!==activity.get() || event==null)return false
        return b.row.ownsTouch(event)
    }
}
