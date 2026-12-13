package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.Rect
import android.view.View
import android.widget.TextView
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** Native catalogue binding is preferred. Restore the proven test-branch
 * playback identity and settled event path; only a single visible bottom
 * selector with native detail and click/combined-label evidence may use
 * the bounded compatibility path. No listener or layout changes. */
internal object SeriesEpisodeLabel {
    @Volatile private var enabled=false
    private val main=Handler(Looper.getMainLooper())
    private var owner=WeakReference<Activity>(null)
    private var editedView=WeakReference<TextView>(null)
    private var cachedEngine=WeakReference<Any>(null)
    private var cachedGeneration=-1L
    private var cachedVideoId:String?=null
    private var cachedEpisode:String?=null
    private var lastRead=0L
    private var lastScan=0L
    private var lastReason=""
    private var lastReport=0L
    private var retryGeneration=-1L
    private var retryVid:String?=null
    private var retries=0
    private fun report(reason:String) {
        val now=SystemClock.uptimeMillis()
        if(reason!=lastReason || now-lastReport>=10000L) { lastReason=reason;lastReport=now;LogUtil.info("选集/合集入口: "+reason);FeatureTrace.feature("series_current_episode_label",Stage.BLOCKED,reason,"series-episode-label") }
    }
    private val task=Runnable { FeatureFaultGuard.run("series-episode-label") { scan(owner.get()) } }
    fun active()=enabled
    fun configure(prefs:RuntimeSettingsValues) {
        val next=prefs.getBoolean("master_on",false)&&prefs.getBoolean("series_current_episode_label",false)
        if(next==enabled)return
        enabled=next
        main.post {
            NativeCatalogEpisode.refresh()
            NativeTextCatalogEpisode.refresh()
            if(!enabled) { RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.EPISODE_LABEL);restore();resetCache() }
            else { lastScan=0L;scan(owner.get()) }
        }
    }
    fun resume(a:Activity) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { resume(a) };return }
        if(owner.get()!==a) { restore();resetCache();owner=WeakReference(a) }
        if(enabled)schedule()
    }
    fun leave(a:Activity?) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { leave(a) };return }
        if(a!=null && owner.get()===a) {
            RuntimeWorkScheduler.cancel(RuntimeWorkScheduler.Route.EPISODE_LABEL);restore();resetCache();owner.clear()
        }
    }
    private fun schedule() {
        RuntimeWorkScheduler.submitOnce(RuntimeWorkScheduler.Route.EPISODE_LABEL,350L,task)
    }
    fun onPlaybackEvent(a:Activity?) {
        if(!enabled || a==null)return
        main.post {
            if(!a.hasWindowFocus() || NativePlaybackSession.currentFor(a)==null)return@post
            if(owner.get()!==a)resume(a)
            // The settled scan validates the new identity and restores an
            // old label if needed; do not trigger text reflow during scrolling.
            schedule()
        }
    }
    private fun resetCache() {
        cachedEngine.clear();cachedGeneration=-1L;cachedVideoId=null
        cachedEpisode=null;lastRead=0L;lastScan=0L
        retryGeneration=-1L;retryVid=null;retries=0
    }
    private fun retry(generation:Long,vid:String) {
        if(retryGeneration!=generation || retryVid!=vid) {
            retryGeneration=generation;retryVid=vid;retries=0
        }
        if(retries<2) {
            retries++
            RuntimeWorkScheduler.submitOnce(RuntimeWorkScheduler.Route.EPISODE_LABEL,650L,task)
        }
    }
    /** Native heading claims take priority; never capture our own fallback as
     * the host's original value. */
    fun releaseFallback(view:TextView) {
        if(editedView.get()===view)restore()
    }
    fun confirmedEpisode(activity:Activity,vid:String,album:Boolean,detail:String):Int? {
        if(!enabled || activity.isDestroyed || activity.isFinishing || MessagePageBoundary.protected(activity))return null
        val engine=NativePlaybackSession.currentFor(activity) ?:return null
        val identity=NativePlaybackSession.identity(engine) ?:return null
        if(identity.owner!==activity || identity.videoId!=vid ||
            NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER)return null
        val info=PlaybackDisplaySnapshot.metadata(identity,activity)
        val episode=if(album && (info?.source!="native-episode-queue" || info?.episode==null))
            AlbumEpisodeIdentity.read(activity.window.decorView,vid,detail) ?:info?.episode else info?.episode
        val value=episode ?: FullSeriesMediaInfo.observedForEngine(engine).episode
        if(!PlaybackDisplaySnapshot.valid(identity) || NativePlaybackSession.currentFor(activity)!==engine)return null
        return SeriesEpisodeLabelPolicy.current(value,detail)
    }
    fun nativeText(v:TextView):String=PlaybackTextCleanup.original(v).toString()
    private fun restore() {
        editedView.get()?.let { PlaybackTextCleanup.release(it,"episode-label") }
        editedView.clear()
    }
    private fun rect(v:View,root:View):Rect? {
        if(!v.isAttachedToWindow || !v.isShown || v.width<=0 || v.height<=0)return null
        var p:View?=v
        while(p!=null) {
            if(p.alpha<=.05f || p.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")return null
            if(p===root)break
            p=p.parent as? View
        }
        if(p!==root)return null
        val local=Rect()
        if(!v.getLocalVisibleRect(local))return null
        val pos=IntArray(2);val base=IntArray(2)
        v.getLocationOnScreen(pos);root.getLocationOnScreen(base)
        local.offset(pos[0]-base[0],pos[1]-base[1])
        return local.takeIf { it.intersect(0,0,root.width,root.height) }
    }
    private fun texts(v:View,depth:Int=0,result:MutableList<TextView>,budget:IntArray=intArrayOf(2200)) {
        if(budget[0]--<=0 || depth>28 || !v.isShown || v.alpha<=.05f || v.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")return
        if(v is TextView)result.add(v)
        for(child in UiTraversalEngine.childList(v)) {
            if(budget[0]<=0)break
            texts(child,depth+1,result,budget)
        }
    }
    private fun nativeFirst(root:View,activity:Activity,vid:String):Boolean {
        val queue=java.util.ArrayDeque<View>()
        queue.add(root)
        var visited=0
        var applied=false
        while(queue.isNotEmpty() && visited++<2200) {
            val node=queue.removeFirst()
            if(!node.isAttachedToWindow || !node.isShown || node.alpha<=.05f ||
                node.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")continue
            if(NativeCatalogEpisode.reconcile(node,activity,vid) ||
                NativeTextCatalogEpisode.reconcile(node,activity,vid))applied=true
            for(child in UiTraversalEngine.childList(node)) {
                if(visited+queue.size>=2200)break
                queue.addLast(child)
            }
        }
        return applied
    }
    private fun selector(root:View):Pair<TextView,String>? {
        val d=root.resources.displayMetrics.density
        val candidates=ArrayList<Pair<TextView,String>>()
        val all=ArrayList<TextView>()
        val budget=intArrayOf(2200)
        texts(root,result=all,budget=budget)
        if(budget[0]<=0)return null
        for(v in all) {
            if(NativeTextCatalogEpisode.owns(v))continue
            val label=nativeText(v)
            if(SeriesEpisodeLabelPolicy.prefixRange(label)==null)continue
            val r=rect(v,root) ?: continue
            if(r.top<root.height*.65f || r.bottom>root.height*.995f)continue
            var p:View?=v
            repeat(6) {
                val node=p ?: return@repeat
                p=node.parent as? View
                val bounds=rect(node,root) ?: return@repeat
                if(bounds.height()/d !in 22f..96f || bounds.width()<root.width*.50f ||
                    bounds.top<root.height*.65f || bounds.bottom>root.height*.995f)return@repeat
                val siblings=ArrayList<TextView>()
                val localBudget=intArrayOf(160)
                texts(node,result=siblings,budget=localBudget)
                if(localBudget[0]<=0)return@repeat
                val detail=siblings.joinToString(" ") { nativeText(it) }
                // Require the actual selector metadata (not the titlebar, episode
                // picker or any random label with the same two characters).
                if(SeriesEpisodeLabelPolicy.hasDetail(detail) &&
                    (SeriesEpisodeLabelPolicy.hasDetail(label) || node.isClickable || node.hasOnClickListeners() || v.isClickable)) {
                    candidates.add(v to detail)
                    p=null
                }
            }
        }
        return candidates.distinctBy { it.first }.singleOrNull()
    }
    fun scan(a:Activity?) {
        if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { scan(a) };return }
        if(a==null || !enabled || a.isDestroyed || a.isFinishing || MessagePageBoundary.protected(a)) { restore();return }
        if(owner.get()!==a) { restore();resetCache();owner=WeakReference(a) }
        if(!a.hasWindowFocus())return
        if(UiWorkBudget.optionalDelay()>0L) { schedule();return }
        val engine=NativePlaybackSession.currentFor(a)
        val page=NativeBusinessResolver.page(a,engine)
        if(engine==null || page==NativeBusinessResolver.Page.UNKNOWN ||
            NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.AUDIO_MANAGER) { restore();resetCache();return }
        val generation=NativePlaybackSession.generation()
        val vid=NativePlaybackSession.videoId(engine)
        if(vid==null) { restore();resetCache();return }
        val now=SystemClock.uptimeMillis()
        val changed=engine!==cachedEngine.get() || generation!=cachedGeneration || vid!=cachedVideoId
        if(changed) {
            restore();resetCache()
            cachedEngine=WeakReference(engine);cachedGeneration=generation;cachedVideoId=vid
        }
        if(!changed && now-lastScan<250L)return
        lastScan=now
        if(nativeFirst(a.window.decorView,a,vid)) {
            restore()
            report("原生选集/合集绑定已处理 page=$page")
            return
        }
        val (view,detail)=selector(a.window.decorView) ?: run {
            restore();report("未找到可见原生标签 page=$page");retry(generation,vid);return
        }
        val album=SeriesEpisodeLabelPolicy.album(nativeText(view))
        if(editedView.get()!==view)restore()
        if(changed || lastRead==0L || now-lastRead>=1200L) {
            cachedEpisode=confirmedEpisode(a,vid,album,detail)?.let { "第"+it+"集" }
            lastRead=if(cachedEpisode!=null)now else 0L
        }
        val number=SeriesEpisodeLabelPolicy.current(cachedEpisode,detail) ?: run {
            restore();report("标签匹配但当前集数未验证 page=$page album=$album");retry(generation,vid);return
        }
        if(NativePlaybackSession.currentFor(a)!==engine || NativePlaybackSession.generation()!=generation ||
            NativePlaybackSession.videoId(engine)!=vid || !view.isShown || !view.isAttachedToWindow)return
        val original=PlaybackTextCleanup.original(view)
        val range=SeriesEpisodeLabelPolicy.prefixRange(original) ?: run { restore();return }
        editedView=WeakReference(view)
        if(!PlaybackTextCleanup.replace(view,"episode-label",range,"第${number}集"))return
        FeatureTrace.feature("series_current_episode_label",Stage.APPLIED,view.javaClass.name+" page="+page+" album="+album,"series-episode-label")
        LogUtil.info("全集选集入口: 已显示第${number}集 generation=$generation")
    }
}
