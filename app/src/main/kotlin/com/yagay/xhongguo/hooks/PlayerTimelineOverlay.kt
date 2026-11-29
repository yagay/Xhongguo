package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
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
import android.widget.TextView
import android.widget.ImageView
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
            FeatureTrace.feature("timeline_enabled",if(reason.contains("已挂载"))Stage.MATCHED else if(reason.contains("配置"))Stage.CONFIG else Stage.BLOCKED,reason.take(320),"timeline-render")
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
        if(old!=null)FeatureTrace.feature("timeline_enabled",Stage.RESTORED,"native progress restored","timeline-render")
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
    private data class Host(val frame:View,val viewport:View,val band:View,val native:View,val direct:Boolean=false)
    private data class Plan(val host:Host,val row:Rect)
    /** Only read geometry. A title container can include empty bottom padding:
     * test its visible content rather than treating its entire background as text. */
    private fun contentBounds(v:View,root:View):Rect? {
        val r=rect(v,root) ?: return null
        if(v is TextView) {
            if(v.text.isNullOrBlank())return null
            val layout=v.layout ?: return r
            val height=layout.height.coerceAtMost((v.height-v.totalPaddingTop-v.totalPaddingBottom).coerceAtLeast(0))
            if(height<=0)return null
            val loc=IntArray(2);val origin=IntArray(2)
            v.getLocationOnScreen(loc);root.getLocationOnScreen(origin)
            val top=loc[1]-origin[1]+v.totalPaddingTop
            val text=Rect(r.left,top,r.right,top+height)
            return text.takeIf { it.intersect(r) }
        }
        return r
    }
    private fun safeRow(root:FrameLayout,host:Host,page:NativeBusinessResolver.Page,
                        ignoreNativeAlpha:Boolean=false):Rect? {
        val d=root.resources.displayMetrics.density
        if(host.direct)return directRow(root,host,ignoreNativeAlpha,binding?.takeIf { it.plan.host.native===host.native }?.plan?.row)
        val vp=rect(host.viewport,root) ?: return null
        val ignore=if(ignoreNativeAlpha)host.native else null
        val nr=rect(host.native,root,ignore) ?: return null
        val br=rect(host.band,root,ignore) ?: return null
        if(nr.height()>d*60 || nr.width()<vp.width()*.65f ||
            vp.width()<root.width*.65f || vp.height()<root.height*.5f)return null
        val nativeBand=TimelineBandGeometry.inlineBand(vp.left,vp.right,vp.bottom,
            br.left,br.top,br.right,br.bottom,d) ?: return null
        // Use the full native host width. The row itself applies configured horizontal margins.
        val left=maxOf(vp.left,br.left)
        val right=minOf(vp.right,br.right)
        var top=maxOf(nativeBand.top,nr.top)
        var bottom=minOf(nativeBand.bottom,nr.bottom)
        val nodes=ArrayList<View>()
        descendants(host.frame) { nodes.add(it) }
        fun overlaps(r:Rect)=r.left<right && r.right>left
        // Whole info, right controls and episode toolbar are exclusion zones.
        for(v in nodes) {
            if(within(v,host.native) || within(host.native,v))continue
            val id=resource(v)
            val selector=NativeMetadataAccess.extendsType(v.javaClass,"com.dragon.read.component.shortvideo.impl.catalogview.KmpShortSeriesCatalogView")
            val info=NativeRightControls.isRoot(v) ||
                NativeMetadataAccess.extendsType(v.javaClass,"com.dragon.read.component.shortvideo.impl.infopanel.ShortSeriesInfoPanelV2") ||
                NativeMetadataAccess.extendsType(v.javaClass,"com.dragon.read.component.shortvideo.impl.infobottom.ShortSeriesInfoBottomView")
            if(id in setOf("acl","hg2","hh") || selector || info) {
                val r=rect(v,root) ?: continue
                if(!overlaps(r))continue
                if((id=="hh" || selector) && page==NativeBusinessResolver.Page.SERIES)bottom=minOf(bottom,r.top)
                else if(r.top<bottom && r.bottom>top)top=maxOf(top,r.bottom)
            }
        }
        // The feed episode entry extends to the video edge; only its actual
        // text and icons are obstacles, not the surrounding empty background.
        if(page==NativeBusinessResolver.Page.FEED) {
            for(title in nodes.filter { resource(it)=="bottom_relate_series_container" }) {
                descendants(title) { v->
                    if(!within(v,host.native) && !within(host.native,v) &&
                        (v is TextView || v is ImageView ||
                            (v !is ViewGroup && !v.contentDescription.isNullOrBlank()))) {
                        val r=contentBounds(v,root)
                        if(r!=null && overlaps(r) && r.top<bottom && r.bottom>top)
                            top=maxOf(top,r.bottom)
                    }
                }
            }
        }
        // New structural route is conservative: text/icons in the proposed
        // row are obstacles even when the new APK no longer has named groups.
        if(host.native===host.band)for(v in nodes) {
            if(within(v,host.native) || within(host.native,v))continue
            if(v !is TextView && v !is ImageView && (v is ViewGroup || v.contentDescription.isNullOrBlank()))continue
            val r=contentBounds(v,root) ?: continue
            if(overlaps(r) && r.top<bottom && r.bottom>top)return null
        }
        val safe=TimelineBandGeometry.fitNativeRow(left,top,right,bottom,
            config.appearance.height,d) ?: return null
        return Rect(safe.left,safe.top,safe.right,safe.bottom)
    }
    /** SDK-native progress can be a thin bottom-aligned view, independent of
     * the video renderer's viewport (notably horizontal videos and album pages).
     * Find the nearest collision-free inline band around its actual rectangle.
     * Do not resize/move the native view or its neighbors. */
    private var directFailure=""
    private fun directRow(root:FrameLayout,host:Host,ignoreNativeAlpha:Boolean=false,previous:Rect?=null):Rect? {
        val d=root.resources.displayMetrics.density
        val r=rect(host.native,root,if(ignoreNativeAlpha)host.native else null) ?: run { directFailure="native bounds unavailable";return null }
        if(r.width()<root.width*.6f || r.top<root.height*.55f || r.height()>d*60) {
            directFailure="native bounds outside playback band";return null
        }
        val h=kotlin.math.ceil(TimelineBandGeometry.COMMON_SAFE_HEIGHT_DP*d).toInt()
        val native=host.native
        // Android SeekBar's track is centered in the padded content area.
        // Use the live native center instead of the bottom of its touch band.
        val center=if(native is SeekBar) {
            val loc=IntArray(2);val origin=IntArray(2)
            native.getLocationOnScreen(loc);root.getLocationOnScreen(origin)
            loc[1]-origin[1]+(native.height+native.paddingTop-native.paddingBottom)/2
        } else r.centerY()
        val obstacles=ArrayList<TimelineBandGeometry.Band>()
        val evidence=ArrayList<String>()
        descendants(root) { v->
            if(v===native || within(v,native) || within(native,v))return@descendants
            if(v !is TextView && v !is ImageView && (v is ViewGroup || v.contentDescription.isNullOrBlank()))return@descendants
            val other=contentBounds(v,root) ?: return@descendants
            if(!Rect.intersects(r,other))return@descendants
            // A large noninteractive artwork/video/background ImageView is a
            // visual underlay, not a foreground control. Small icons remain obstacles.
            if(v is ImageView && !v.isClickable && !v.hasOnClickListeners() &&
                v.contentDescription.isNullOrBlank() && other.width()>=root.width*.65f &&
                other.height()>=root.height*.35f)return@descendants
            if(v is ImageView && v.drawable==null && v.contentDescription.isNullOrBlank())return@descendants
            obstacles.add(TimelineBandGeometry.Band(other.left,other.top,other.right,other.bottom))
            if(evidence.size<8)evidence.add(v.javaClass.name+"#"+resource(v)+":"+other)
        }
        fun band(x:Rect)=TimelineBandGeometry.Band(x.left,x.top,x.right,x.bottom)
        val result=TimelineBandGeometry.directBand(band(r),h,center,obstacles,previous?.let(::band))
        directFailure=if(result==null)"requiredPx=$h native=$r center=$center obstacles="+evidence.joinToString(";") else ""
        return result?.let { Rect(it.left,it.top,it.right,it.bottom) }
    }
    private fun directPlan(root:FrameLayout):Plan? {
        val candidates=ArrayList<View>()
        descendants(root) { v->
            if(!NativeUiContract.isVideoSeekBar(v))return@descendants
            val r=rect(v,root) ?: return@descendants
            if(r.width()<root.width*.6f || r.top<root.height*.55f || r.height()>root.resources.displayMetrics.density*60)return@descendants
            candidates.add(v)
        }
        val seek=candidates.singleOrNull() ?: run {
            report("原生进度定位: 候选="+candidates.size+" types="+candidates.take(5).joinToString { it.javaClass.name+":"+resource(it) })
            return null
        }
        val host=Host(root,root,seek,seek,true)
        val row=directRow(root,host) ?: run {
            report("原生进度定位: 已识别 "+seek.javaClass.name+" bounds="+rect(seek,root)+"；安全行空间不足 "+directFailure)
            return null
        }
        return Plan(host,row)
    }
    private fun resolve(root:FrameLayout,page:NativeBusinessResolver.Page):Plan? {
        val frames=ArrayList<View>()
        descendants(root) { if(isDragFrame(it) && rect(it,root)!=null)frames.add(it) }
        val plans=ArrayList<Plan>()
        for(frame in frames) {
            val nodes=ArrayList<View>()
            descendants(frame) { nodes.add(it) }
            fun unique(id:String,predicate:(View)->Boolean={true})=
                nodes.filter { resource(it)==id && predicate(it) }.singleOrNull()
            val legacyViewport=unique("i5d") { it.javaClass.simpleName=="RoundFrameLayout" }
            val legacyBand=unique("hvk") { it is FrameLayout && (it.parent as? View)?.let { p->resource(p)=="i3i" }==true }
            val legacyNative=legacyBand?.parent as? View
            val legacy=if(legacyViewport!=null && legacyBand!=null && legacyNative!=null &&
                nodes.any { NativeUiContract.isVideoSeekBar(it) && within(it,legacyNative) })
                Host(frame,legacyViewport,legacyBand,legacyNative) else null
            val host=legacy ?: run {
                val viewport=nodes.filter { NativeMetadataAccess.extendsType(it.javaClass,
                    "com.dragon.read.component.shortvideo.impl.v2.view.holder.RoundFrameLayout") &&
                    rect(it,root)?.let { r->r.width()>=root.width*.65f && r.height()>=root.height*.5f }==true }.singleOrNull()
                    ?: return@run null
                val seek=nodes.filter { NativeUiContract.isVideoSeekBar(it) &&
                    rect(it,root)?.let { r->r.width()>=root.width*.65f && r.height()<=root.resources.displayMetrics.density*60 }==true }.singleOrNull()
                    ?: return@run null
                if(within(viewport,seek) || within(seek,viewport))return@run null
                // Hide only the native seekbar itself; no unverified parent
                // container, sibling gesture layer or other playback control.
                Host(frame,viewport,seek,seek)
            } ?: continue
            val row=safeRow(root,host,page) ?: continue
            plans.add(Plan(host,row))
        }
        return plans.singleOrNull() ?: if(plans.isEmpty())directPlan(root) else null
    }
    private class Binding(val root:FrameLayout,var plan:Plan,val row:NativeTimelineRow,
        val engine:Any,val generation:Long,val videoId:String?,val oldAlpha:Float) {
        fun dispose() {
            runCatching { (row.parent as? ViewGroup)?.removeView(row) }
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
        val row=NativeTimelineRow(a,config.appearance) { f->seek(engine,s,f) }
        if(!row.fits(p.row.width(),p.row.height(),s.duration)) {
            report("原生进度区域不足以容纳统一尺寸 row=${p.row} "+row.visualSummary());return
        }
        row.update(s)
        row.onFirstDraw={
            FeatureTrace.feature("timeline_enabled",Stage.APPLIED,"canvas drawn page="+NativeBusinessResolver.page(a,engine)+" native="+p.host.native.javaClass.name,"timeline-render")
        }
        val created=Binding(root,p,row,engine,s.generation,s.videoId,original)
        try {
            root.addView(row,FrameLayout.LayoutParams(p.row.width(),p.row.height(),
                android.view.Gravity.TOP or android.view.Gravity.LEFT).apply {
                leftMargin=p.row.left;topMargin=p.row.top
            })
            binding=created
            p.host.native.alpha=0f
            row.bringToFront()
            LogUtil.incr("timelineInlineAttached")
            report("统一时间行已挂载 page=${NativeBusinessResolver.page(a,engine)} row=${p.row} native=${p.host.native.javaClass.name} nativeHeightDp=${p.row.height()/root.resources.displayMetrics.density} movedViews=0 "+row.visualSummary())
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
            val currentRow=if(old.root===root) safeRow(root,old.plan.host,page,true) else null
            if(old.root===root && old.same(engine,s) && old.row.isAttachedToWindow &&
                currentRow!=null && old.row.fits(currentRow.width(),currentRow.height(),s.duration)) {
                // Layout animations and SDK alpha writes are not session changes.
                // Relayout the owned row in place rather than remove/recreate.
                if(currentRow!=old.plan.row) {
                    old.plan=Plan(old.plan.host,currentRow)
                    old.row.layoutParams=FrameLayout.LayoutParams(currentRow.width(),currentRow.height(),
                        android.view.Gravity.TOP or android.view.Gravity.LEFT).apply {
                        leftMargin=currentRow.left;topMargin=currentRow.top
                    }
                    FeatureTrace.feature("timeline_enabled",Stage.OBSERVED,"native band repositioned "+currentRow,"timeline-render")
                }
                if(old.plan.host.native.alpha>0.05f)old.plan.host.native.alpha=0f
                old.row.bringToFront()
                old.row.update(s)
                return
            }
            val reason=when {
                old.root!==root->"root changed"
                !old.same(engine,s)->"playback identity changed"
                !old.row.isAttachedToWindow->"row detached"
                currentRow==null->"native band invalid "+directFailure
                else->"row no longer fits"
            }
            FeatureTrace.feature("timeline_enabled",Stage.BLOCKED,reason,"timeline-render")
            detach()
        }
        val now=SystemClock.uptimeMillis()
        if(now-lastScan<350L)return
        lastScan=now
        val plan=resolve(root,page)
        if(plan==null) { if(!lastReason.startsWith("原生进度定位:"))report("统一时间行未找到安全原生宿主 page=$page");return }
        mount(a,root,plan,engine,s)
    }
    fun ownsTouch(a:Activity?,event:MotionEvent?):Boolean {
        val b=binding ?: return false
        if(a!==activity.get() || event==null)return false
        return b.row.ownsTouch(event)
    }
}
