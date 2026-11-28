package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Field

/**
 * Keep one verified native playback session alive during in-app navigation.
 * Never swallow stop/release, move video views, or force foreground launches.
 * The native series manager handles actual series exits separately.
 */
internal object InAppPlaybackContinuity {
    private val main = Handler(Looper.getMainLooper())
    @Volatile var enabled = false
        private set
    private data class Contract(val engine: Method, val set: Method, val flag: Field)
    private var contract: Contract? = null
    private var wrapperRef = WeakReference<Any>(null)
    private var foreground = WeakReference<Activity>(null)
    private data class Hold(val engine: Any, val owner: Activity, val reason: String,
        val began: Long, var wrapper: Any? = null, var previous: Boolean? = null)
    @Volatile private var held: Hold? = null
    private var playerNavigationUntil = 0L
    private var internalUntil = 0L
    private var userLeaving = false
    private var invisibleDepth = 0
    private var drawerOwner = WeakReference<Activity>(null)
    private var drawerEngine = WeakReference<Any>(null)
    private var drawerEpoch = 0L
    private var drawerOpenedAt = 0L
    private var lastPauseTraceAt = 0L
    private data class Retired(
        val engine: WeakReference<Any>, val owner: WeakReference<Activity>,
        val successor: WeakReference<Any>, val successorOwner: WeakReference<Activity>,
        val videoId: String?
    )
    @Volatile private var retired: Retired? = null
    private val handoffPause = ThreadLocal<Any?>()
    fun isHandoffPause(candidate: Any?): Boolean = candidate != null && handoffPause.get() === candidate

    /** A new engine has actually started, not merely been allocated/preloaded.
     * Pause the exact previous engine, even if navigation already cleared its Hold.
     * Snapshot must already point at the successor so old callbacks cannot take ownership. */
    fun onConfirmedReplacement(previous: Any?, previousOwner: Activity?, next: Any,
                               nextOwner: Activity?, previousVideoId: String?) {
        if (!enabled || !onMain() || previous == null || previous === next ||
            !NativePlaybackSession.isEngine(previous) || NativeSeriesMiniBridge.ownsEngine(previous)) return
        if (held?.engine === previous) clear("confirmed-player-replacement")
        if (drawerEngine.get() === previous) clearDrawer()
        val record = Retired(WeakReference(previous),WeakReference(previousOwner),
            WeakReference(next),WeakReference(nextOwner),previousVideoId)
        retired = record
        fun pausePrevious() {
            if (!enabled || retired !== record || NativePlaybackSession.engine() !== next ||
                NativeSeriesMiniBridge.ownsEngine(previous) || !NativePlaybackSession.playing(previous)) return
            // Do not turn a legitimately reused engine back off when its video changed.
            if (record.videoId != null && NativePlaybackSession.videoId(previous) != record.videoId) return
            safely("player-handoff-pause") {
                handoffPause.set(previous)
                try {
                    previous.javaClass.getMethod("pause").invoke(previous)
                    LogUtil.incr("continuityOldEnginePause")
                    log("新播放器已接管，暂停旧实例 old=" + System.identityHashCode(previous) +
                        " new=" + System.identityHashCode(next))
                } finally { handoffPause.remove() }
            }
        }
        pausePrevious()
        // One bounded confirmation/retry for asynchronous native pause. Never
        // keep pausing an engine after ownership changed again.
        main.postDelayed({
            if (retired !== record || NativePlaybackSession.engine() !== next) return@postDelayed
            if (NativePlaybackSession.playing(previous)) pausePrevious()
            log("播放器交接确认 oldState=" + NativePlaybackSession.state(previous) +
                " newState=" + NativePlaybackSession.state(next))
        },250L)
    }

    /** Prevent a retired page's delayed resume from reviving its same video
     * over the currently confirmed different page. Allow native reuse for
     * a different video and normal navigation back to its original owner. */
    fun blocksRetiredStart(candidate: Any?, activity: Activity?): Boolean {
        val r = retired ?: return false
        if (!enabled || !onMain() || candidate == null || r.engine.get() !== candidate ||
            activity == null || r.owner.get() == null || r.owner.get() === activity ||
            r.successorOwner.get() !== activity || r.successor.get() !== NativePlaybackSession.currentFor(activity) ||
            r.videoId == null || NativePlaybackSession.videoId(candidate) != r.videoId ||
            NativeSeriesMiniBridge.ownsEngine(candidate)) return false
        LogUtil.incr("continuityRetiredStartBlocked")
        log("阻止已交接的旧页面延迟恢复播放 engine=" + System.identityHashCode(candidate))
        return true
    }
    private fun clearDrawer() {
        drawerOwner.clear()
        drawerEngine.clear()
        drawerOpenedAt = 0L
        ++drawerEpoch
    }

    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()
    private fun log(message: String) = LogUtil.info("持续播放 V2: $message")
    private fun playerPage(a: Activity?) =
        NativeBusinessResolver.page(a, NativePlaybackSession.engine()) != NativeBusinessResolver.Page.UNKNOWN
    private fun valid(a: Activity?) = a != null && !a.isFinishing && !a.isDestroyed
    private fun currentEngine(a: Activity?) = NativePlaybackSession.currentFor(a)
        ?: a?.let { SystemMediaBridge.currentMiniEngine(it) }
    private fun safely(reason: String, block: () -> Unit) {
        try { block() } catch (e: Throwable) { LogUtil.error("持续播放 V2: $reason",e) }
    }

    fun configure(context: Context, requested: Boolean) {
        if (enabled && !requested) {
            clear("disabled")
            retired = null
            clearDrawer()
            wrapperRef.clear()
            internalUntil = 0L
            playerNavigationUntil = 0L
        }
        enabled = requested
    }

    private fun bindWrapper(h: Hold, w: Any?) {
        val c = contract ?: return
        if (w == null || h.wrapper === w || c.engine.invoke(w) !== h.engine) return
        // Set W only after identity and the original flag are verified.
        val old = c.flag.getBoolean(w)
        c.set.invoke(w,true)
        h.wrapper = w
        h.previous = old
        LogUtil.incr("continuityWithoutSurface")
        log("已开启原生无 Surface 播放 reason=" + h.reason + " previous=$old")
    }
    private fun clear(reason: String) {
        val h = held ?: return
        held = null
        safely("restore-without-surface") {
            val w = h.wrapper
            val c = contract
            val previous = h.previous
            if (w != null && c != null && previous != null &&
                c.engine.invoke(w) === h.engine &&
                NativeMetadataAccess.call(h.engine,"isReleased") != true &&
                !NativeSeriesMiniBridge.ownsEngine(h.engine)) c.set.invoke(w,previous)
        }
        log("结束导航保护 reason=$reason previous=" + h.reason)
    }
    private fun begin(a: Activity, reason: String) {
        if (!enabled || !onMain() || !valid(a) || !playerPage(a) || userLeaving ||
            AudioFocusCoordinator.blocksPauseProtection() || !PlaybackCoordinator.permitsAutomaticPlayback() ||
            SystemClock.uptimeMillis() < playerNavigationUntil || NativeSeriesMiniBridge.busy()) return
        val e = currentEngine(a) ?: return
        if (!NativePlaybackSession.playing(e)) return
        val old = held
        if (old?.engine === e && old.owner === a) return
        clear("replace-hold")
        val h = Hold(e,a,reason,SystemClock.uptimeMillis())
        held = h
        safely("initial-wrapper") { bindWrapper(h,wrapperRef.get()) }
        LogUtil.incr("inAppContinuityNavigation")
        log("已确认原生播放会话 reason=$reason")
    }
    fun beforeTab(a: Activity, tab: String) {
        if (!enabled) return
        if (tab == "首页") { clearDrawer(); clear("home-tab") }
        else {
            internalUntil = SystemClock.uptimeMillis() + 2500L
            begin(a,"tab:$tab")
        }
    }
    fun beforeLaunch(a: Activity?, intent: Intent?) {
        if (!enabled || a == null || intent == null) return
        val target = intent.component ?: runCatching { intent.resolveActivity(a.packageManager) }.getOrNull() ?: return
        if (target.packageName != a.packageName || intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0) return
        val type = runCatching { Class.forName(target.className,false,a.classLoader) }.getOrNull()
        if (NativeBusinessResolver.knownPage(type) != NativeBusinessResolver.Page.UNKNOWN ||
            target.className in setOf(NativeHookContract.MAIN,NativeHookContract.SERIES)) {
            clearDrawer()
            clear("native-player-launch")
            playerNavigationUntil = SystemClock.uptimeMillis() + 5000L
            return
        }
        internalUntil = SystemClock.uptimeMillis() + 2500L
        begin(a,"activity:" + target.className.substringAfterLast('.'))
    }
    fun beforeActivityPause(a: Activity?) {
        if (a == null || !enabled || userLeaving) return
        if (SystemClock.uptimeMillis() <= internalUntil) begin(a,"internal-activity-pause")
    }
    fun onUserLeave(a: Activity?) {
        // Home/Recents/external navigation are governed by the existing
        // background mode. Explicit in-app Activity transitions remain armed.
        if (SystemClock.uptimeMillis() <= internalUntil) return
        userLeaving = true
        clearDrawer()
        clear("external-user-leave")
    }
    fun onResumed(a: Activity?) {
        if (a == null) return
        foreground = WeakReference(a)
        if (retired?.owner?.get() === a) retired = null
        userLeaving = false
        if (!enabled) return
        val h = held ?: return
        if (a === h.owner && h.reason.startsWith("activity:")) clear("owner-resumed")
        else if (a !== h.owner && playerPage(a)) clear("another-player-page")
    }
    fun onDestroyed(a: Activity?) {
        if (foreground.get() === a) foreground.clear()
        if (drawerOwner.get() === a) clearDrawer()
        if (held?.owner === a) clear("owner-destroyed")
    }
    fun cancelAudioRecovery() { clearDrawer(); clear("audio-interruption") }
    fun observeEngine(engine: Any?, action: String, activity: Activity?) {
        if (!enabled || engine == null) return
        if ((action == "play" || action == "start") && drawerEngine.get() !== engine) clearDrawer()
        if (drawerEngine.get() === engine && (action == "pause" || action == "stop" || action.startsWith("release"))) clearDrawer()
        val h = held ?: return
        if ((action == "play" || action == "start") && engine !== h.engine) clear("new-engine")
        if (engine === h.engine && (action == "pause" || action == "stop" || action.startsWith("release")))
            clear("native-$action")
    }

    private fun lifecycleStack(): Boolean {
        val stack = Thread.currentThread().stackTrace
        if (stack.any { it.methodName in setOf("onAudioFocusChange","onCompletion","onError","release","stop","playNext") ||
            (it.className == NativeHookContract.SERIES && it.methodName in setOf("finish","onCreate","onResume")) }) return false
        return invisibleDepth > 0 || stack.any {
            (it.className.startsWith("com.dragon.read.") || it.className.startsWith("androidx.") ||
                it.className.startsWith("com.ss.android.videoshop.") || it.className == "j65.v1") &&
                (it.methodName in setOf("onPause","onStop","onHiddenChanged","onInvisible","onContextInvisible",
                    "setUserVisibleHint","onTabUnselected","onLifeCycleOnPause","onLifeCycleOnStop",
                    "onWindowVisibilityChanged","onVisibilityChanged") ||
                    it.className == "j65.v1" && it.methodName == "a" ||
                    it.className.endsWith("VideoFeedTabFragmentImpl") && it.methodName in setOf("U0","df","E4"))
        }
    }
    fun keepLifecyclePause(candidate: Any?): Boolean {
        val h = held ?: return false
        if (!enabled || userLeaving || candidate !== h.engine || !valid(h.owner) ||
            AudioFocusCoordinator.blocksPauseProtection() || !PlaybackCoordinator.permitsAutomaticPlayback() ||
            SystemMediaBridge.userTransportActive() || SystemClock.uptimeMillis() < playerNavigationUntil ||
            !NativePlaybackSession.playing(h.engine) || !lifecycleStack()) return false
        LogUtil.incr("inAppContinuityLifecyclePause")
        log("保留已确认会话的页面生命周期播放 reason=" + h.reason)
        return true
    }

    /** Diagnostic only: an unclassified native pause must still be honored.
     * This captures obfuscated business frames without a repeated log flood. */
    fun observeUnclassifiedPause(candidate: Any?) {
        if (!enabled || candidate == null || candidate !== NativePlaybackSession.engine()) return
        val now = SystemClock.uptimeMillis()
        if (now - lastPauseTraceAt < 750L) return
        lastPauseTraceAt = now
        val trace = Thread.currentThread().stackTrace.filter {
            !it.className.startsWith("java.") && !it.className.startsWith("android.os.") &&
                !it.className.startsWith("com.yagay.")
        }.take(24).joinToString(" <- ") { it.className + "." + it.methodName }
        log("原生暂停放行 drawer=" + (drawerEngine.get() === candidate) +
            " hold=" + (held?.engine === candidate) + " stack=" + trace)
    }

    fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String?, audit: HookBindingAudit,
                front: () -> Activity?) {
        if (pkg != TargetNames.CN_PACKAGE || version != NativeHookContract.APK_VERSION) return
        try {
            fun load(s: String) = Class.forName(s,false,loader)
            fun method(type: Class<*>, name: String, result: Class<*>, vararg args: Class<*>) =
                type.getDeclaredMethod(name,*args).apply { require(returnType == result); isAccessible = true }
            val w = load("l65.x")
            val bool = Boolean::class.javaPrimitiveType!!
            val c = Contract(method(w,"I",load(NativeHookContract.ENGINE)),method(w,"W",Void.TYPE,bool),
                w.getDeclaredField("S").apply { require(type == bool); isAccessible = true })
            val feed = load("com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl")
            val series = load("j65.v1")
            val fragment = load(NativeHookContract.FRAGMENT)
            val seriesFragment = series.getDeclaredField("c").apply { require(type == fragment); isAccessible = true }
            fun hook(m: Method, name: String, block: (XposedInterface.Chain) -> Any?) =
                audit.attempt(name,m.toGenericString()) {
                    module.hook(m).setId(name).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain -> block(chain) })
                }
            val pause = hook(method(w,"pause",Void.TYPE),"continuity-wrapper-pause") { chain ->
                val obj = chain.thisObject
                val e = if (contract != null && enabled && obj != null)
                    runCatching { c.engine.invoke(obj) }.getOrNull() else null
                val a = front()
                // A delayed lifecycle pause may arrive without a tab-click callback.
                if (e != null && onMain() && a != null && currentEngine(a) === e && lifecycleStack() &&
                    (invisibleDepth > 0 || SystemClock.uptimeMillis() <= internalUntil))
                    safely("late-wrapper-begin") { begin(a,"native-wrapper-invisible") }
                if (e != null && keepLifecyclePause(e)) {
                    held?.let { safely("wrapper-pause-flag") { bindWrapper(it,obj) } }
                    LogUtil.incr("continuityWrapperPause")
                    null
                } else chain.proceed()
            }
            val resume = hook(method(w,"resume",Void.TYPE),"continuity-wrapper-resume") { chain ->
                val obj = chain.thisObject
                if (contract != null && enabled && obj != null && onMain()) safely("wrapper-resume") {
                    val e = c.engine.invoke(obj)
                    val a = front()
                    if (e != null && (NativePlaybackSession.engine() === e || currentEngine(a) === e)) {
                        wrapperRef = WeakReference(obj)
                        held?.takeIf { it.engine === e }?.let { bindWrapper(it,obj) }
                    }
                }
                chain.proceed()
            }
            fun invisible(m: Method, label: String, owner: (Any?) -> Activity?): Boolean =
                hook(m,label) { chain ->
                    val a = runCatching { owner(chain.thisObject) }.getOrNull()
                    val allowed = contract != null && enabled && onMain() && a != null &&
                        (a.hasWindowFocus() || SystemClock.uptimeMillis() <= internalUntil) &&
                        !userLeaving && SystemClock.uptimeMillis() >= playerNavigationUntil
                    if (!allowed || a == null) chain.proceed()
                    else {
                        safely("invisible-begin") { begin(a,label) }
                        invisibleDepth++
                        try { chain.proceed() } finally { invisibleDepth-- }
                    }
                }
            // Verified in classes4.dex: df() sets v=true and dispatches
            // k0(1,"feed_tab_drawer") / cx4.o(true); E4() reverses both.
            // Preserve native UI and protect only the playing engine during
            // the drawer event and its synchronous downstream callbacks.
            val drawerOpen = hook(method(feed,"df",Void.TYPE),"continuity-feed-drawer-open") { chain ->
                val a = NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                val e = currentEngine(a)
                val allowed = contract != null && enabled && onMain() && a != null &&
                    a.hasWindowFocus() && e != null && NativePlaybackSession.playing(e) &&
                    PlaybackCoordinator.permitsAutomaticPlayback() && !AudioFocusCoordinator.blocksPauseProtection()
                if (!allowed || a == null || e == null) chain.proceed()
                else {
                    clearDrawer()
                    drawerOwner = WeakReference(a)
                    drawerEngine = WeakReference(e)
                    drawerOpenedAt = SystemClock.uptimeMillis()
                    internalUntil = drawerOpenedAt + 2500L
                    safely("drawer-open") { begin(a,"feed-drawer") }
                    log("刷剧原生侧栏展开 df，保护当前播放会话")
                    LogUtil.incr("continuityFeedDrawerOpen")
                    invisibleDepth++
                    try { chain.proceed() } finally { invisibleDepth-- }
                }
            }
            val drawerClose = hook(method(feed,"E4",Void.TYPE),"continuity-feed-drawer-close") { chain ->
                val a = NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                val selected = onMain() && a != null && drawerOwner.get() === a
                if (selected) invisibleDepth++
                try { chain.proceed() } finally {
                    if (selected) {
                        invisibleDepth--
                        clearDrawer()
                        if (held?.owner === a && held?.reason == "feed-drawer") clear("drawer-closed")
                        log("刷剧原生侧栏关闭 E4")
                    }
                }
            }
            val f = invisible(method(feed,"U0",Void.TYPE),"continuity-feed-invisible") {
                NativeMetadataAccess.call(it,"getActivity") as? Activity
            }
            val s = invisible(method(series,"a",Void.TYPE),"continuity-series-invisible") {
                it?.let { o -> NativeMetadataAccess.call(seriesFragment.get(o),"getActivity") as? Activity }
            }
            // Observe original wrapper identity even when the current episode
            // begins before NativePlaybackSession confirms its first frame.
            val i = hook(c.engine,"continuity-wrapper-identity") { chain ->
                val result = chain.proceed()
                if (contract != null && enabled && onMain() && result != null &&
                    result === NativePlaybackSession.engine() && chain.thisObject != null)
                    wrapperRef = WeakReference(chain.thisObject)
                result
            }
            if (pause && resume && f && s && i) {
                contract = c
                log("官方无 Surface 及页面不可见合同已绑定 drawer=" + (drawerOpen && drawerClose))
            } else log("原生合同不完整，仅保留通用暂停保护")
        } catch (e: Throwable) { LogUtil.error("持续播放 V2 原生合同绑定失败",e) }
    }
}
