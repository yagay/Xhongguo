package com.yagay.xhongguo.hooks

import android.app.Activity
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/** Presentation-only observer. It never pauses/starts an engine or owns a
 * Surface. Probe the exact original host, not the migrated mini renderer.
 * Poll only while there is a navigation/retained presentation; no tree scan. */
internal object PlayerVisibilityController {
    private val main=Handler(Looper.getMainLooper())
    private val feed=WeakHashMap<Activity,Boolean>()
    private data class Watch(val owner:WeakReference<Activity>,val engine:WeakReference<Any>,
        val generation:Long,var front:()->Activity?,var allowed:()->Boolean,
        var deliver:(PlayerVisibilityPolicy.State)->Unit,
        var candidate:PlayerVisibilityPolicy.State=PlayerVisibilityPolicy.State.UNKNOWN,
        var stable:Int=0,var delivered:PlayerVisibilityPolicy.State?=null,var idle:Int=0)
    private var active:Watch?=null
    private var tickAt=0L
    private val tick=Runnable { tickAt=0L;sample() }
    private fun schedule(delay:Long) {
        val due=android.os.SystemClock.uptimeMillis()+delay
        if(tickAt!=0L && tickAt<=due)return
        main.removeCallbacks(tick);tickAt=due
        main.postAtTime(tick,due)
    }
    private fun alive(a:Activity)=!a.isFinishing && !a.isDestroyed
    fun feedSelected(a:Activity,selected:Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        if(feed[a]!=selected)UiWorkBudget.navigation("feed-selected")
        feed[a]=selected
        wake()
    }
    fun feedNavigation(a:Activity) {
        // Don't assert a hidden page on touch; the native b1 callback and
        // original host geometry are the authoritative confirmation.
        UiWorkBudget.navigation("feed-tab")
        feed.remove(a)
        wake()
    }
    fun resolve(owner:Activity,target:Activity,engine:Any):PlayerVisibilityPolicy.State {
        if(Looper.myLooper()!=Looper.getMainLooper() || !alive(owner) || !alive(target) ||
            owner.taskId!=target.taskId || owner.packageName!=target.packageName ||
            NativePlaybackSession.currentFor(owner)!==engine ||
            PlaybackCoordinator.isAppBackground())return PlayerVisibilityPolicy.State.UNKNOWN
        val page=NativeBusinessResolver.knownPage(owner.javaClass)
        val other=NativeBusinessResolver.knownPage(target.javaClass)!=NativeBusinessResolver.Page.UNKNOWN
        val host=PageMiniPresentation.originalHost(owner,engine) ?:
            NativeHostContractResolver.existingHost(NativeHostContractResolver.observedWrapper(engine),engine)
        val attached=host?.isAttachedToWindow==true
        val fraction=host?.takeIf { it.width>0 && it.height>0 }?.let {
            val rect=Rect()
            if(!it.isShown || !it.getGlobalVisibleRect(rect))0.0
            else ((rect.width().toDouble()*rect.height())/(it.width.toDouble()*it.height)).coerceIn(0.0,1.0)
        }
        val selected=if(page==NativeBusinessResolver.Page.SERIES)PageMiniPresentation.selectedPage(owner) else null
        val mapped=when(page) {
            NativeBusinessResolver.Page.SERIES->PlayerVisibilityPolicy.Page.SERIES
            NativeBusinessResolver.Page.FEED->PlayerVisibilityPolicy.Page.FEED
            else->PlayerVisibilityPolicy.Page.OTHER
        }
        return PlayerVisibilityPolicy.decide(PlayerVisibilityPolicy.Evidence(owner===target,other,mapped,selected,
            if(page==NativeBusinessResolver.Page.FEED)feed[owner] else null,fraction,attached))
    }
    fun watch(owner:Activity,engine:Any,front:()->Activity?,allowed:()->Boolean,
              deliver:(PlayerVisibilityPolicy.State)->Unit) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val gen=NativePlaybackSession.generation()
        val w=active
        if(w!=null && w.owner.get()===owner && w.engine.get()===engine && w.generation==gen) {
            w.front=front;w.allowed=allowed;w.deliver=deliver
            // Repeated pause notifications cannot postpone an already scheduled probe.
            w.idle=0
            return
        }
        active=Watch(WeakReference(owner),WeakReference(engine),gen,front,allowed,deliver)
        schedule(120L)
    }
    fun wake() {
        val w=active ?: return
        w.idle=0
        schedule(80L)
    }
    fun cancel() { active=null;tickAt=0L;main.removeCallbacks(tick) }
    fun destroyed(a:Activity) {
        feed.remove(a)
        if(active?.owner?.get()===a)cancel()
    }
    fun engineEvent(engine:Any,action:String) {
        val w=active ?: return
        if(action=="play" && (w.engine.get()!==engine || w.generation!=NativePlaybackSession.generation()) ||
            (w.engine.get()===engine && (action=="stop" || action.startsWith("release"))))cancel()
        else if(action=="play" || action=="pause")wake()
    }
    private fun sample() {
        val w=active ?: return
        val owner=w.owner.get();val engine=w.engine.get()
        if(owner==null || engine==null || !alive(owner) || !w.allowed() ||
            NativePlaybackSession.currentFor(owner)!==engine ||
            NativePlaybackSession.generation()!=w.generation || PlaybackCoordinator.isAppBackground()) {
            cancel();return
        }
        val target=w.front()
        val state=if(target==null || !target.hasWindowFocus())PlayerVisibilityPolicy.State.UNKNOWN
            else runCatching { resolve(owner,target,engine) }.getOrDefault(PlayerVisibilityPolicy.State.UNKNOWN)
        if(w.candidate==state)w.stable++ else { w.candidate=state;w.stable=1 }
        val hasPresentation=PageMiniPresentation.hasLivePresentation(owner) || InAppAudioBar.hasPage(owner)
        // Normal is authoritative immediately on an actual selected series
        // page. Other visibility changes get two samples to avoid animations.
        val normalSeries=hasPresentation && state==PlayerVisibilityPolicy.State.NORMAL && target===owner &&
            PageMiniPresentation.selectedPage(owner)=="page_series"
        // Before the first mount, leave a bounded observation window for
        // an actual navigation to settle. A delayed detail selection must
        // not be lost because the source page was still visible at 120ms.
        val normalSettled=state!=PlayerVisibilityPolicy.State.NORMAL || hasPresentation || w.idle>=5
        if(state!=PlayerVisibilityPolicy.State.UNKNOWN && normalSettled && (w.stable>=2 || normalSeries) &&
            state!=w.delivered) {
            w.delivered=state
            LogUtil.info("统一播放器可见性: "+state+" generation="+w.generation+
                " selected="+PageMiniPresentation.selectedPage(owner)+" presentation="+hasPresentation)
            FeatureFaultGuard.run("presentation-visibility") { w.deliver(state) }
        }
        if(active!==w)return
        val live=PageMiniPresentation.hasLivePresentation(owner) || InAppAudioBar.hasPage(owner)
        if(live || ++w.idle<9)schedule(if(live)400L else 160L)
        else cancel()
    }
}
