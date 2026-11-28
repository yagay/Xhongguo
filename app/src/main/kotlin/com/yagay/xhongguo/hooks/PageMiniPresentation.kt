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
        var display: Activity? = null,var mini: FrameLayout? = null)
    private var contract: Contract? = null
    private var lease: Lease? = null
    private var dismissedGeneration = -1L
    private var epoch = 0L
    private var pendingOwner = java.lang.ref.WeakReference<Activity>(null)
    private var dismissedOwner = java.lang.ref.WeakReference<Activity>(null)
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
            NativePlaybackSession.generation() == dismissedGeneration) return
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
                Lease(owner,engine,wrapper,original,gen,reason).also { lease = it }
            }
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
                active.mini = host
                active.display = target
                runCatching {
                    c.bind.invoke(wrapper,host,null,false,false,false,null)
                    require(c.host.invoke(wrapper) === host)
                    true
                }.onFailure { LogUtil.error("V3 页面小窗绑定失败",it) }.getOrDefault(false)
            }
            if (!ok) { dismissedGeneration = gen; hide("mount-failed"); return }
            val host = active.mini
            log("绑定同一播放器 engine=" + System.identityHashCode(engine) + " page=" + target.javaClass.simpleName)
            main.postDelayed({
                if (lease !== active || active.mini !== host) return@postDelayed
                val available = runCatching { NativeMetadataAccess.call(c.holder.get(wrapper),"isSurfaceAvailable") }.getOrNull()
                log("Surface 检测 available=$available state=" + NativePlaybackSession.state(engine))
                InAppMiniPlayer.describeTransferred(engine,"page-host-check")
                if (available == false) {
                    dismissedGeneration = gen
                    hide("surface-unavailable")
                }
            },1400L)
        } catch (e: Throwable) {
            LogUtil.error("V3 页面小窗显示失败",e)
            dismissedGeneration = gen
            hide("mount-exception")
        }
    }
    fun hide(reason: String,expected: Any? = null) {
        val l = lease
        if (expected != null && l != null && l.engine !== expected) return
        invalidatePending()
        if (l == null) return
        val c = contract ?: return
        val restored = runCatching {
            if (valid(c,l) && l.mini != null && c.host.invoke(l.wrapper) === l.mini) {
                c.bind.invoke(l.wrapper,l.original,null,false,false,false,null)
                c.host.invoke(l.wrapper) === l.original
            } else true
        }.onFailure { LogUtil.error("V3 页面小窗恢复宿主失败",it) }.getOrDefault(false)
        if (restored) {
            lease = null
            InAppMiniPlayer.unmountTransferred(l.engine)
            log("恢复原生宿主 reason=$reason")
        } else log("恢复未确认，保留现有宿主 reason=$reason")
    }
    fun beforeNativeExit(owner: Activity) {
        if (lease?.owner === owner) hide("native-exit")
        else if (pendingOwner.get() === owner) invalidatePending()
    }
    fun returnedToPlayer(owner: Activity) {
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
        hide("expand")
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
