package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Activity
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.Rect
import android.text.SpannableStringBuilder
import android.text.SpannedString
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** UI-only label substitution in the visible full-series bottom selector.
 * No click listener, layout params, padding, visibility or player state changes. */
internal object SeriesEpisodeLabel {
    @Volatile private var enabled=false
    private val main=Handler(Looper.getMainLooper())
    private var owner=WeakReference<Activity>(null)
    private data class Edit(val view:WeakReference<TextView>,val original:CharSequence,val applied:String)
    private var edit:Edit?=null
    private var cachedEngine=WeakReference<Any>(null)
    private var cachedGeneration=-1L
    private var cachedVideoId:String?=null
    private var cachedEpisode:String?=null
    private var lastRead=0L
    private var lastScan=0L
    private var lastReason=""
    private var lastReport=0L
    private fun report(reason:String) {
        val now=SystemClock.uptimeMillis()
        if(reason!=lastReason || now-lastReport>=10000L) { lastReason=reason;lastReport=now;LogUtil.info("选集/合集入口: "+reason);FeatureTrace.feature("series_current_episode_label",Stage.BLOCKED,reason,"series-episode-label") }
    }
    private val task=Runnable { FeatureFaultGuard.run("series-episode-label") { scan(owner.get()) } }
    fun active()=enabled
    fun configure(prefs:SharedPreferences) {
        val next=prefs.getBoolean("master_on",false)&&prefs.getBoolean("series_current_episode_label",false)
        if(next==enabled)return
        enabled=next
        main.post {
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
        if(!RuntimeWorkScheduler.pending(RuntimeWorkScheduler.Route.EPISODE_LABEL))
            RuntimeWorkScheduler.submit(RuntimeWorkScheduler.Route.EPISODE_LABEL,350L,task)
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
    }
    fun nativeText(v:TextView):String {
        val e=edit
        return if(e?.view?.get()===v && v.text.toString()==e.applied)e.original.toString() else v.text.toString()
    }
    private fun restore() {
        val e=edit ?: return
        edit=null
        val v=e.view.get() ?: return
        if(v.text.toString()==e.applied)v.text=e.original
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
    private fun texts(v:View,depth:Int=0,result:MutableList<TextView>) {
        if(depth>28 || !v.isShown || v.alpha<=.05f || v.tag=="XHONGGUO_IN_APP_VIDEO_WINDOW")return
        if(v is TextView)result.add(v)
        if(v is ViewGroup)for(i in 0 until v.childCount)texts(v.getChildAt(i),depth+1,result)
    }
    private fun selector(root:View):Pair<TextView,String>? {
        val d=root.resources.displayMetrics.density
        val candidates=ArrayList<Pair<TextView,String>>()
        val all=ArrayList<TextView>()
        texts(root,result=all)
        for(v in all) {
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
                texts(node,result=siblings)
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
        if(a==null || !enabled || a.isDestroyed || a.isFinishing) { restore();return }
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
        val (view,detail)=selector(a.window.decorView) ?: run { restore();report("未找到可见原生标签 page=$page");return }
        val album=SeriesEpisodeLabelPolicy.album(nativeText(view))
        if(page==NativeBusinessResolver.Page.FEED && !album) { restore();return }
        if(edit?.view?.get()!==view)restore()
        if(changed || lastRead==0L || now-lastRead>=1200L) {
            val shared=MediaMetadataRepository.sharedNative(a,engine)
            val info=if(shared!=null)shared.observed else if(page==NativeBusinessResolver.Page.FEED)
                HomeFeedMediaInfo.read(a,engine) else FullSeriesMediaInfo.read(a,engine)
            if(NativePlaybackSession.currentFor(a)!==engine || NativePlaybackSession.generation()!=generation ||
                NativePlaybackSession.videoId(engine)!=vid) { restore();resetCache();return }
            // UGC header owns the exact video model; use only when the model
            // VID equals the confirmed active engine. Do not infer from the
            // total, feed position, or an adjacent preloaded video.
            cachedEpisode=if(album)AlbumEpisodeIdentity.read(a.window.decorView,vid,detail) ?: info.episode else info.episode
            if(cachedEpisode==null)cachedEpisode=FullSeriesMediaInfo.observedForEngine(engine).episode
            lastRead=now
        }
        val number=SeriesEpisodeLabelPolicy.current(cachedEpisode,detail) ?: run { restore();report("标签匹配但当前集数未验证 page=$page album=$album");return }
        val old=edit
        val original=if(old?.view?.get()===view && view.text.toString()==old.applied)old.original
            else SpannedString(view.text)
        val range=SeriesEpisodeLabelPolicy.prefixRange(original) ?: run { restore();return }
        val replacement=SpannableStringBuilder(original).replace(range.first,range.last+1,"第${number}集")
        if(view.text.toString()==replacement.toString())return
        edit=Edit(WeakReference(view),original,replacement.toString())
        view.text=replacement
        FeatureTrace.feature("series_current_episode_label",Stage.APPLIED,view.javaClass.name+" page="+page+" album="+album,"series-episode-label")
        LogUtil.info("全集选集入口: 已显示第${number}集 generation=$generation")
    }
}
