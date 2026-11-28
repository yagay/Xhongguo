package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method
import java.lang.reflect.Field

/** V3 presentation only. The official adapter retains ownership of its
 * engine and queue; only the native video host changes. */
internal object PageMiniPresentation {
    private val main = Handler(Looper.getMainLooper())
    private data class Contract(val engine: Method,val host: Method,val bind: Method,val holder: Field)
    private data class Lease(val owner: Activity,val engine: Any,val wrapper: Any,
        val original: FrameLayout,val generation: Long,val reason: String,
        val snapshot: NativeVideoHostBridge.Snapshot,
        var display: Activity? = null,var mini: FrameLayout? = null,var returning: Boolean = false)
    private var contract: Contract? = null
    private var lease: Lease? = null
    private var dismissedGeneration = -1L
    private var epoch = 0L
    private var pendingOwner = java.lang.ref.WeakReference<Activity>(null)
    private var dismissedOwner = java.lang.ref.WeakReference<Activity>(null)
    private var returningOwner = java.lang.ref.WeakReference<Activity>(null)
    private var returnEpoch = 0L
    fun navigationStarted(owner:Activity) {
        // Only an actual new hidden-page event may end the return gate.
        if (returningOwner.get() === owner && lease?.returning != true) {
            returningOwner.clear()
            ++returnEpoch
        }
    }
    private fun invalidatePending() {
        ++epoch
        pendingOwner.clear()
    }
    fun hasPresentation(owner: Activity): Boolean =
        lease?.owner === owner || pendingOwner.get() === owner || dismissedOwner.get() === owner
    private data class SeriesPages(val presenter: Field,val pager: Field,val adapter: Field,val key: Method)
    private var seriesPages: SeriesPages? = null
    private fun pageKey(owner: Activity): String? = runCatching {
        val p = seriesPages ?: return@runCatching null
        val presenter = p.presenter.get(owner) ?: return@runCatching null
        val pager = p.pager.get(presenter) ?: return@runCatching null
        val adapter = p.adapter.get(presenter) ?: return@runCatching null
        val index = NativeMetadataAccess.call(pager,"getCurrentItem") as? Int ?: return@runCatching null
        p.key.invoke(adapter,index) as? String
    }.getOrNull()
    private fun mayPresent(owner: Activity,target: Activity): Boolean =
        target !== owner || NativeBusinessResolver.knownPage(owner.javaClass) != NativeBusinessResolver.Page.SERIES ||
            pageKey(owner) == "page_series_detail"
    private fun log(s: String) = LogUtil.info("V3 页面小窗: $s")
    fun install(loader: ClassLoader,pkg: String,version: String?) {
        if (pkg != TargetNames.CN_PACKAGE || version != NativeHookContract.APK_VERSION) return
        try {
            fun load(name: String) = Class.forName(name,false,loader)
            val w = load("l65.x")
            val q = load("q65.a")
            val b = Boolean::class.javaPrimitiveType!!
            fun m(name: String,result: Class<*>,vararg args: Class<*>) =
                w.getDeclaredMethod(name,*args).apply { require(returnType == result); isAccessible=true }
            contract = Contract(m("I",load(NativeHookContract.ENGINE)),m("D",FrameLayout::class.java),
                m("z",Void.TYPE,FrameLayout::class.java,q,b,b,b,java.lang.Integer::class.java),
                w.getDeclaredField("g").apply { require(type == q); isAccessible=true })
            val presenter = load("nt4.a1")
            val adapter = load("s15.c")
            seriesPages = SeriesPages(
                load(NativeHookContract.SERIES).getDeclaredField("a").apply { require(type == presenter); isAccessible=true },
                presenter.getDeclaredField("h").apply { require(type == load("y75.d")); isAccessible=true },
                presenter.getDeclaredField("i").apply { require(type == adapter); isAccessible=true },
                adapter.getDeclaredMethod("c",Int::class.javaPrimitiveType!!).apply { require(returnType == String::class.java); isAccessible=true })
            log("官方视频宿主和外层分页签名已绑定")
        } catch (e: Throwable) { LogUtil.error("V3 页面小窗合同不可用",e) }
    }
    private fun alive(a: Activity) = !a.isFinishing && !a.isDestroyed
    private fun valid(c: Contract,l: Lease) =
        NativeMetadataAccess.call(l.engine,"isReleased") != true &&
            c.engine.invoke(l.wrapper) === l.engine && !NativeSeriesMiniBridge.ownsEngine(l.engine)
    fun schedule(owner: Activity,engine: Any,wrapper: Any,front: () -> Activity?,
                 current: () -> Boolean,reason: String,attempt: Int = 0) {
        if (!InAppMiniPlayer.displayEnabled || contract == null ||
            NativePlaybackSession.generation() == dismissedGeneration ||
            returningOwner.get() === owner || lease?.returning == true) return
        val ticket = ++epoch
        pendingOwner = java.lang.ref.WeakReference(owner)
        val gen = NativePlaybackSession.generation()
        main.postDelayed({
            if (ticket != epoch) return@postDelayed
            pendingOwner.clear()
            if (!InAppMiniPlayer.displayEnabled ||
                PlaybackCoordinator.isAppBackground() || !current() ||
                NativePlaybackSession.generation() != gen ||
                !NativePlaybackSession.confirmedPlaying(engine)) return@postDelayed
            val target = front() ?: return@postDelayed
            if (!alive(target) || target.packageName != owner.packageName || target.taskId != owner.taskId ||
                !target.hasWindowFocus()) {
                if (attempt < 3) schedule(owner,engine,wrapper,front,current,reason,attempt+1)
                return@postDelayed
            }
            if (!mayPresent(owner,target)) {
                log("当前已在正常播放页，取消过期小窗请求")
                return@postDelayed
            }
            mount(owner,engine,wrapper,target,gen,reason)
        },if (attempt == 0) 240L else 300L)
    }
    private fun mount(owner: Activity,engine: Any,wrapper: Any,target: Activity,gen: Long,reason: String) {
        val c = contract ?: return
        if (NativeSeriesMiniBridge.ownsEngine(engine) || !mayPresent(owner,target)) return
        try {
            val old = lease
            if (old != null && (old.engine !== engine || old.wrapper !== wrapper || old.owner !== owner)) {
                hide("new-page-session")
                if (lease != null) return
            }
            val active = lease ?: run {
                val original = c.host.invoke(wrapper) as? FrameLayout ?: return
                if (!original.isAttachedToWindow || c.engine.invoke(wrapper) !== engine) return
                val snapshot = NativeVideoHostBridge.snapshot(wrapper,engine,original) ?: return
                Lease(owner,engine,wrapper,original,gen,reason,snapshot).also { lease = it }
            }
            if (active.returning || returningOwner.get() === owner) return
            if (!valid(c,active)) { hide("owner-invalid"); return }
            if (active.mini != null && c.host.invoke(wrapper) !== active.mini) {
                InAppMiniPlayer.unmountTransferred(engine)
                lease = null
                return
            }
            if (active.display === target && active.mini?.isAttachedToWindow == true) return
            val actions = InAppMiniPlayer.DisplayActions(
                { NativePlaybackSession.playing(engine) },
                { toggle(active) }, { expand(active) },
                { dismissedGeneration = NativePlaybackSession.generation()
                    dismissedOwner = java.lang.ref.WeakReference(owner)
                    hide("user-close") })
            val ok = InAppMiniPlayer.mountTransferred(target,engine,actions) { host ->
                val previous = active.mini ?: active.original
                val ok = NativeVideoHostBridge.mount(wrapper,engine,previous,host)
                if (ok || NativeVideoHostBridge.bound(wrapper,engine,host)) {
                    active.mini = host
                    active.display = target
                }
                ok
            }
            if (!ok) { dismissedGeneration = gen; hide("mount-failed"); return }
            val host = active.mini
            log("绑定同一播放器 engine=" + System.identityHashCode(engine) + " page=" + target.javaClass.simpleName)
            if (host != null) NativeVideoHostBridge.verify(wrapper,engine,host,"page-mini",
                { lease === active && !active.returning && active.mini === host }, { ready ->
                    InAppMiniPlayer.describeTransferred(engine,"page-host-check")
                    if (!ready) {
                        dismissedGeneration = gen
                        hide("surface-unavailable")
                    }
                })
        } catch (e: Throwable) {
            LogUtil.error("V3 页面小窗显示失败",e)
            dismissedGeneration = gen
            hide("mount-exception")
        }
    }
    fun hide(reason: String,expected: Any? = null): Boolean {
        val l = lease
        if (expected != null && l != null && l.engine !== expected) return true
        invalidatePending()
        if (l == null) return true
        val c = contract ?: return false
        if (l.returning && reason !in setOf("native-exit","activity-destroy","session-replaced")) return true
        val restored = runCatching {
            if (valid(c,l) && l.mini != null && c.host.invoke(l.wrapper) === l.mini) {
                NativeVideoHostBridge.restore(l.wrapper,l.engine,l.mini,l.snapshot)
            } else true
        }.onFailure { LogUtil.error("V3 页面小窗恢复宿主失败",it) }.getOrDefault(false)
        if (!restored) {
            log("恢复未确认，保留现有宿主 reason=$reason")
            return false
        }
        val verifyReturn = reason in setOf("player-visible","original-owner-resumed","expand","home-tab") &&
            NativeVideoHostBridge.bound(l.wrapper,l.engine,l.original)
        if (verifyReturn) {
            l.returning = true
            // Old overlay must not cover the restored native renderer while
            // the new holder lays out. Keep its bookkeeping until verified.
            InAppMiniPlayer.setTransferredVisible(l.engine,false)
            NativeVideoHostBridge.verify(l.wrapper,l.engine,l.original,"normal-return",
                { lease === l && l.returning }, { ready ->
                    if (lease === l) {
                        lease = null
                        InAppMiniPlayer.unmountTransferred(l.engine)
                        log("正常视频宿主归还 ready=$ready reason=$reason")
                    }
                })
        } else {
            lease = null
            InAppMiniPlayer.unmountTransferred(l.engine)
            log("恢复原生宿主 reason=$reason")
        }
        return true
    }
    fun beforeNativeExit(owner: Activity) {
        if (lease?.owner === owner) hide("native-exit")
        else if (pendingOwner.get() === owner) invalidatePending()
    }
    fun returnedToPlayer(owner: Activity) {
        if (hasPresentation(owner)) {
            returningOwner = java.lang.ref.WeakReference(owner)
            val ticket=++returnEpoch
            main.postDelayed({ if(ticket==returnEpoch && lease?.returning!=true) returningOwner.clear() },1800L)
        }
        if (pendingOwner.get() === owner) invalidatePending()
        if (lease?.owner === owner) hide("player-visible")
        if (dismissedOwner.get() === owner) {
            dismissedOwner.clear()
            dismissedGeneration = -1L
        }
    }
    fun onResumed(a: Activity) {
        val l = lease ?: return
        if (l.display !== a && a === l.owner) hide("original-owner-resumed")
    }
    fun onDestroyed(a: Activity) {
        if (pendingOwner.get() === a) invalidatePending()
        if (returningOwner.get() === a) { returningOwner.clear(); ++returnEpoch }
        if (dismissedOwner.get() === a) {
            dismissedOwner.clear()
            dismissedGeneration = -1L
        }
        val l = lease ?: return
        if (l.display === a || l.owner === a) hide("activity-destroy")
    }
    fun onEngine(engine: Any,action: String,owner: Activity?) {
        val l = lease ?: return
        if (action == "play" && (l.engine !== engine || owner != null && owner !== l.owner))
            hide("session-replaced")
        else if (l.engine === engine && (action == "stop" || action.startsWith("release")))
            hide("native-$action")
    }
    private fun toggle(l: Lease) {
        if (lease !== l || NativePlaybackSession.engine() !== l.engine) return
        runCatching {
            val play = !NativePlaybackSession.playing(l.engine)
            if (play) { if (!AudioFocusCoordinator.userPlayAllowed()) return }
            else AudioFocusCoordinator.userPaused()
            l.engine.javaClass.getMethod(if (play) "play" else "pause").invoke(l.engine)
        }.onFailure { LogUtil.error("V3 页面小窗播放控制失败",it) }
    }
    private fun expand(l: Lease) {
        if (lease !== l) return
        val target = l.display ?: return
        returningOwner = java.lang.ref.WeakReference(l.owner)
        val ticket=++returnEpoch
        main.postDelayed({ if(ticket==returnEpoch && lease?.returning!=true) returningOwner.clear() },1800L)
        if (!hide("expand")) return
        if (!alive(l.owner)) return
        if (target === l.owner) {
            when (NativeBusinessResolver.knownPage(l.owner.javaClass)) {
                NativeBusinessResolver.Page.FEED -> InAppMiniPlayer.openHomeTab?.invoke(l.owner)
                NativeBusinessResolver.Page.SERIES -> runCatching {
                    if (pageKey(l.owner) == "page_series_detail") l.owner.onBackPressed()
                }.onFailure { LogUtil.error("V3 小窗返回详情播放页失败",it) }
                else -> Unit
            }
        } else if (target.taskId == l.owner.taskId) runCatching {
            target.startActivity(Intent(target,l.owner.javaClass).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }.onFailure { LogUtil.error("V3 小窗返回播放页失败",it) }
    }
}
