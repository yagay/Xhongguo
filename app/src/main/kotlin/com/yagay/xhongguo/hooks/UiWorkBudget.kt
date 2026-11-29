package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.ContextWrapper
import android.view.View
import java.lang.ref.WeakReference
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import com.yagay.xhongguo.LogUtil

/** Main-thread navigation quiet window; never gate native playback or input. */
internal object UiWorkBudget {
    private var until=0L
    private var lastMark=0L
    private var firstMark=0L
    private var sampling=false
    private var start=0L
    private var lastFrame=0L
    private var longest=0L
    private var gaps=0
    private var missedFrameGaps=0
    private var refreshPeriodNs=16_666_667L
    private var frames=0
    // A shared-player transfer has an independent bounded lifetime. A native
    // render callback may arrive before Y4, so keep evidence of the exact
    // destination host and require the subsequent adopted ownership.
    private class Handoff(val source:WeakReference<Activity>,val engine:WeakReference<Any>,
        val started:Long,val deadline:Long) {
        var target=WeakReference<Activity>(null)
        var framedOwner=WeakReference<Activity>(null)
        var framedHost=WeakReference<View>(null)
        var framedEngine=WeakReference<Any>(null)
    }
    private var handoff:Handoff?=null
    // Hold optional layout/media work across drag AND settling. The
    // observer is restricted to a vertical ViewPager2's own RecyclerView.
    private var scrollView=WeakReference<View>(null)
    private var scrollOwner=WeakReference<Activity>(null)
    private var scrollUntil=0L
    private var touchOwner=WeakReference<Activity>(null)
    private var touchUntil=0L
    private var touchDownX=0f
    private var touchDownY=0f
    private var verticalDrag=false
    /** Existing Activity dispatch observer, before original input dispatch.
     * No input consumption, hierarchy scan, new global touch hook or per-move
     * reflection. A short initial hold also covers the pre-DRAGGING interval. */
    fun touch(activity:Activity?,event:android.view.MotionEvent?) {
        if(activity==null || event==null || Looper.myLooper()!=Looper.getMainLooper())return
        val now=SystemClock.uptimeMillis()
        when(event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if(NativeBusinessResolver.knownPage(activity.javaClass)==NativeBusinessResolver.Page.UNKNOWN ||
                    NativePlaybackSession.currentFor(activity)==null || !activity.hasWindowFocus())return
                touchOwner=WeakReference(activity)
                touchDownX=event.x;touchDownY=event.y;verticalDrag=false
                touchUntil=now+220L
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                if(touchOwner.get()!==activity)return
                if(!verticalDrag) {
                    val dx=kotlin.math.abs(event.x-touchDownX)
                    val dy=kotlin.math.abs(event.y-touchDownY)
                    if(dy>android.view.ViewConfiguration.get(activity).scaledTouchSlop && dy>dx) {
                        verticalDrag=true
                        navigation("player-touch-drag")
                        LogUtil.info("滑动保护触摸兜底启动")
                    }
                }
                if(verticalDrag)touchUntil=now+260L
            }
            android.view.MotionEvent.ACTION_UP,android.view.MotionEvent.ACTION_CANCEL -> {
                if(touchOwner.get()!==activity)return
                touchUntil=if(verticalDrag)now+450L else 0L
                verticalDrag=false
                touchOwner.clear()
            }
        }
    }
    fun touchDelay(now:Long):Long {
        val owner=touchOwner.get()
        if(owner!=null && (owner.isDestroyed || !owner.hasWindowFocus())) {
            touchOwner.clear();touchUntil=0L;verticalDrag=false
        }
        return if(touchUntil>now)minOf(touchUntil,now+100L) else 0L
    }
    fun scrollState(view:View,owner:Activity,state:Int) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val now=SystemClock.uptimeMillis()
        if(state==0) {
            if(scrollView.get()===view) {
                scrollView.clear();scrollOwner.clear();scrollUntil=0L
                until=maxOf(until,now+160L)
                LogUtil.info("滑动保护结束 state=idle")
                reportHotPaths()
            }
            return
        }
        if(state!=1 && state!=2)return
        if(scrollView.get()!==view || scrollUntil<=now) {
            navigation("native-vertical-pager")
            LogUtil.info("滑动保护开始 state=$state")
        }
        scrollView=WeakReference(view);scrollOwner=WeakReference(owner)
        scrollUntil=now+6000L
    }
    private fun scrollDelay(now:Long):Long {
        val view=scrollView.get() ?: return 0L
        val owner=scrollOwner.get()
        if(now>=scrollUntil || !view.isAttachedToWindow || owner==null || owner.isDestroyed || !owner.hasWindowFocus()) {
            scrollView.clear();scrollOwner.clear();scrollUntil=0L
            reportHotPaths()
            return 0L
        }
        return minOf(scrollUntil,now+150L)
    }
    private class Episode(val engine:WeakReference<Any>,var vid:String?,val started:Long,val deadline:Long,
        val previousVid:String?) {
        var framed=false
        var confirmed=false
    }
    private var episode:Episode?=null
    private var lastEpisodeEngine=WeakReference<Any>(null)
    private var lastEpisodeVid:String?=null
    fun episodeRequested(engine:Any,vid:String?,previous:Any?,previousVid:String?) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        if(previous===engine && previousVid==vid)return
        if(previous==null && lastEpisodeEngine.get()===engine && lastEpisodeVid==vid)return
        val now=SystemClock.uptimeMillis()
        val active=episode
        if(active!=null && active.engine.get()===engine && active.vid==vid && now<active.deadline)return
        lastEpisodeEngine=WeakReference(engine);lastEpisodeVid=vid
        episode=Episode(WeakReference(engine),vid,now,now+1600L,if(previous===engine)previousVid else null)
        navigation("native-episode-request")
        LogUtil.info("切集保护开始 engine="+System.identityHashCode(engine)+" vid="+vid)
    }
    fun episodeFrame(engine:Any) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val e=episode ?: return
        val vid=NativePlaybackSession.videoId(engine) ?: return
        if(e.engine.get()!==engine || !matchEpisodeId(e,vid))return
        e.framed=true
        finishEpisode(e)
    }
    fun episodeConfirmed(engine:Any,vid:String?) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val e=episode ?: return
        if(e.engine.get()!==engine || vid==null || !matchEpisodeId(e,vid))return
        e.confirmed=true
        finishEpisode(e)
    }
    private fun matchEpisodeId(e:Episode,vid:String):Boolean {
        if(e.vid==null) {
            if(vid==e.previousVid)return false
            e.vid=vid
            LogUtil.info("切集保护: 后续确认视频身份")
        }
        return e.vid==vid
    }
    private fun finishEpisode(e:Episode) {
        if(episode!==e || !e.framed || !e.confirmed)return
        episode=null
        until=maxOf(until,SystemClock.uptimeMillis()+180L)
        LogUtil.info("切集保护结束 reason=native-render-and-owner elapsed="+(SystemClock.uptimeMillis()-e.started)+"ms")
    }
    private fun episodeDelay(now:Long):Long {
        val e=episode ?: return 0L
        if(now>=e.deadline || e.engine.get()==null) {
            episode=null
            LogUtil.info("切集保护结束 reason=timeout elapsed="+(now-e.started)+"ms")
            return 0L
        }
        return minOf(e.deadline,now+150L)
    }
    private fun live(now:Long=SystemClock.uptimeMillis()):Handoff? {
        val h=handoff ?: return null
        if(now>=h.deadline || h.engine.get()==null) {
            handoff=null
            LogUtil.info("全集交接保护结束 reason=timeout elapsed="+(now-h.started)+"ms")
            return null
        }
        return h
    }
    fun beginSeriesHandoff(engine:Any?,source:Activity?) {
        if(Looper.myLooper()!=Looper.getMainLooper() || engine==null || source==null ||
            NativeBusinessResolver.knownPage(source.javaClass)!=NativeBusinessResolver.Page.FEED)return
        val now=SystemClock.uptimeMillis()
        val prior=live(now)
        if(prior!=null && prior.engine.get()===engine && prior.source.get()===source)return
        handoff=Handoff(WeakReference(source),WeakReference(engine),now,now+2200L)
        navigation("native-series-entry")
        LogUtil.info("全集交接保护开始 engine="+System.identityHashCode(engine))
    }
    fun seriesAdopted(engine:Any,owner:Activity) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val h=live() ?: return
        if(h.engine.get()!==engine || h.source.get()===owner ||
            NativeBusinessResolver.knownPage(owner.javaClass)!=NativeBusinessResolver.Page.SERIES)return
        h.target=WeakReference(owner)
        finishIfReady(h)
    }
    fun surfaceFirstFrame(engine:Any,host:View) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val h=live() ?: return
        if(h.engine.get()!==engine || !host.isAttachedToWindow)return
        var context:android.content.Context?=host.context
        var owner:Activity?=null
        repeat(10) {
            val c=context
            if(c is Activity) { owner=c;return@repeat }
            if(c is ContextWrapper)context=c.baseContext else context=null
        }
        val a=owner ?: return
        if(a===h.source.get() || NativeBusinessResolver.knownPage(a.javaClass)!=NativeBusinessResolver.Page.SERIES)return
        h.framedOwner=WeakReference(a)
        h.framedHost=WeakReference(host)
        h.framedEngine=WeakReference(engine)
        finishIfReady(h)
    }
    private fun finishIfReady(h:Handoff) {
        val owner=h.target.get() ?: return
        if(handoff!==h || h.framedOwner.get()!==owner || h.framedEngine.get()!==h.engine.get() ||
            h.framedHost.get()?.isAttachedToWindow!=true || NativePlaybackSession.currentFor(owner)!==h.engine.get())return
        handoff=null
        until=maxOf(until,SystemClock.uptimeMillis()+100L)
        LogUtil.info("全集交接保护结束 reason=surface-first-frame elapsed="+(SystemClock.uptimeMillis()-h.started)+"ms")
    }
    fun delay():Long {
        val now=SystemClock.uptimeMillis()
        val h=live(now)
        val deadline=if(h!=null)minOf(h.deadline,now+150L) else 0L
        return (maxOf(until,deadline,episodeDelay(now),scrollDelay(now),touchDelay(now))-now).coerceAtLeast(0L)
    }
    fun busy()=delay()>0L
    // Cheap check for framework hot paths. Deadlines are updated only on main,
    // and the normal budget path validates focus/attachment and clears stale owners.
    fun fastInteractive():Boolean =
        Looper.myLooper()==Looper.getMainLooper() &&
            maxOf(scrollUntil,touchUntil)>SystemClock.uptimeMillis()
    private var skippedVisibility=0
    private var skippedAdds=0
    private var skippedInflates=0
    private var skippedBinds=0
    fun deferHotPath(kind:Int) {
        when(kind) { 0->skippedVisibility++;1->skippedAdds++;2->skippedInflates++;3->skippedBinds++ }
    }
    private fun reportHotPaths() {
        if(skippedVisibility+skippedAdds+skippedInflates+skippedBinds==0)return
        LogUtil.info("滑动热路径合并 visibility=$skippedVisibility add=$skippedAdds inflate=$skippedInflates bind=$skippedBinds")
        skippedVisibility=0;skippedAdds=0;skippedInflates=0;skippedBinds=0
    }
    fun interactive():Boolean {
        if(Looper.myLooper()!=Looper.getMainLooper())return false
        val now=SystemClock.uptimeMillis()
        return scrollDelay(now)>0L || touchDelay(now)>0L
    }
    private var optionalUntil=0L
    // Optional tasks share a small post-work spacing window, independent of
    // transport/lifecycle policy. Never hold native animation or input.
    fun optionalDelay():Long=maxOf(delay(),(optionalUntil-SystemClock.uptimeMillis()).coerceAtLeast(0L))
    fun finishOptional() {
        if(Looper.myLooper()==Looper.getMainLooper())optionalUntil=SystemClock.uptimeMillis()+24L
    }
    fun navigation(reason:String) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val now=SystemClock.uptimeMillis()
        if(now-lastMark<75L)return
        if(now>=until)firstMark=now
        lastMark=now
        until=maxOf(until,minOf(now+320L,firstMark+900L))
        if(!sampling) {
            val hz=runCatching { NativePlaybackSession.owner()?.window?.decorView?.display?.refreshRate }.getOrNull()
            refreshPeriodNs=if(hz!=null && hz in 24f..240f)(1_000_000_000.0/hz).toLong() else 16_666_667L
            sampling=true;start=now;lastFrame=0;longest=0;gaps=0;missedFrameGaps=0;frames=0
            Choreographer.getInstance().postFrameCallback(frame)
            LogUtil.info("性能切页开始 reason="+reason)
        }
    }
    fun renderWork() {
        if(Looper.myLooper()==Looper.getMainLooper())
            until=maxOf(until,SystemClock.uptimeMillis()+150L)
    }
    private val frame=object:Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos:Long) {
            if(lastFrame!=0L) {
                val gap=(frameTimeNanos-lastFrame)/1_000_000L
                longest=maxOf(longest,gap)
                if(gap>=24L)gaps++
                if(frameTimeNanos-lastFrame>refreshPeriodNs*3/2)missedFrameGaps++
            }
            lastFrame=frameTimeNanos;frames++
            if(SystemClock.uptimeMillis()-start<1100L)Choreographer.getInstance().postFrameCallback(this)
            else {
                sampling=false
                LogUtil.info("性能切页采样 callbacks=$frames gap24ms=$gaps maxGapMs=$longest refreshPeriodNs=$refreshPeriodNs refreshGapCount=$missedFrameGaps (Choreographer interval, not video FPS)")
            }
        }
    }
    fun record(label:String,started:Long) {
        val elapsed=SystemClock.uptimeMillis()-started
        if(elapsed>=8L)LogUtil.info("性能耗时 $label ${elapsed}ms")
    }
}
