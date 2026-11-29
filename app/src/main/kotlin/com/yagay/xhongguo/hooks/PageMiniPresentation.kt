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
        var display: Activity? = null,var mini: FrameLayout? = null,var returning: Boolean = false,
        var fixed:Boolean=false)
    private var contract: Contract? = null
    private var lease: Lease? = null
    private val cycle = VideoPresentationCoordinator.Cycle()
    private val mountTicket = PresentationEpoch()
    private var deferred: (() -> Unit)? = null
    private var pendingOwner = java.lang.ref.WeakReference<Activity>(null)
    private var dismissedOwner = java.lang.ref.WeakReference<Activity>(null)
    private var failedOwner = java.lang.ref.WeakReference<Activity>(null)
    private fun fail(owner:Activity) {
        failedOwner=java.lang.ref.WeakReference(owner)
        cycle.fail()
    }
    private var returningOwner = java.lang.ref.WeakReference<Activity>(null)
    fun navigationStarted(owner:Activity) {
        if (returningOwner.get() === owner) {
            returningOwner.clear()
            cycle.leaveNormal()
        } else if (cycle.state==VideoPresentationCoordinator.State.NORMAL ||
            cycle.state==VideoPresentationCoordinator.State.FAILED && failedOwner.get()!==owner)
            cycle.leaveNormal()
    }
    private fun finishReturn(l:Lease,ready:Boolean,reason:String) {
        if(lease!==l) return
        if(!ready) failedOwner=java.lang.ref.WeakReference(l.owner)
        else if(failedOwner.get()===l.owner) failedOwner.clear()
        lease=null
        InAppMiniPlayer.unmountTransferred(l.engine)
        if(returningOwner.get()===l.owner) returningOwner.clear()
        val again=cycle.finishRestore(ready)
        log("正常视频宿主归还 ready=$ready reason=$reason next="+cycle.state)
        val request=deferred
        deferred=null
        if(again && request!=null) {
            failedOwner.clear()
            main.post { request() }
        }
    }
    private fun invalidatePending() {
        mountTicket.invalidate()
        pendingOwner.clear()
        deferred=null
    }
    fun hasPresentation(owner: Activity): Boolean =
        lease?.owner === owner || pendingOwner.get() === owner || dismissedOwner.get() === owner ||
            returningOwner.get() === owner || failedOwner.get()===owner
    private data class SeriesPages(val presenter: Field,val pager: Field,val adapter: Field,val key: Method)
    private var seriesPages: SeriesPages? = null
    private var modernPage:Pair<Field,Field>?=null
    private fun pageKey(owner: Activity): String? = runCatching {
        modernPage?.let { (presenter,key) ->
            return@runCatching key.get(presenter.get(owner)) as? String
        }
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
        if(pkg!=TargetNames.CN_PACKAGE)return
        if(version=="7.4.7.67") {
            runCatching {
                val d=NativeHostContractResolver.resolve(loader) ?: error("host")
                require(d.wrapper.name=="sc5.y")
                val e=d.wrapper.getDeclaredMethod("F").apply { require(returnType==d.engine.type);isAccessible=true }
                val h=d.wrapper.getDeclaredMethod("z").apply { require(returnType==FrameLayout::class.java);isAccessible=true }
                val presenter=Class.forName("yy4.b1",false,loader)
                val f=Class.forName(NativeHookContract.SERIES,false,loader).getDeclaredField("a").apply { require(type==presenter);isAccessible=true }
                val key=presenter.getDeclaredField("j").apply { require(type==String::class.java);isAccessible=true }
                modernPage=f to key
                contract=Contract(e,h,d.bind,d.holder)
                log("74767 官方宿主及外层 page key 已绑定")
            }.onFailure { LogUtil.error("74767 页面小窗合同不可用",it) }
            return
        }
        if(version!=NativeHookContract.APK_VERSION)return
        try {
            fun load(name: String) = Class.forName(name,false,loader)
            val core=ReferenceHostContract.resolve(loader)
            contract=Contract(core.engine,core.host,core.bind,ReferenceHostContract.holderField(core))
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
        if (!InAppMiniPlayer.displayEnabled ||
            dismissedOwner.get() === owner || returningOwner.get() === owner) return
        if(contract==null || !NativeVideoHostBridge.available()) {
            InAppAudioBar.fallback(owner,engine,reason)
            return
        }
        if (lease?.returning==true) {
            cycle.leaveNormal()
            pendingOwner=java.lang.ref.WeakReference(owner)
            deferred={ schedule(owner,engine,wrapper,front,current,reason) }
            log("恢复期间保留新小窗请求 reason=$reason")
            return
        }
        if (!cycle.requestMini()) return
        val ticket = mountTicket.next()
        pendingOwner = java.lang.ref.WeakReference(owner)
        val gen = NativePlaybackSession.generation()
        main.postDelayed({
            if (!mountTicket.valid(ticket)) return@postDelayed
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
            mount(owner,engine,wrapper,target,gen,reason,current)
        },if (attempt == 0) 240L else 300L)
    }
    private fun mount(owner: Activity,engine: Any,wrapper: Any,target: Activity,gen: Long,reason: String,
                      current:()->Boolean,compatibility:Boolean=false) {
        val c = contract ?: return
        if (NativeSeriesMiniBridge.ownsEngine(engine) || !mayPresent(owner,target)) return
        try {
            val old = lease
            if (old != null && (old.engine !== engine || old.wrapper !== wrapper || old.owner !== owner)) {
                hide("new-page-session")
                if (lease != null) return
            }
            val active = lease ?: run {
                val original = c.host.invoke(wrapper) as? FrameLayout
                if(original==null || !original.isAttachedToWindow || c.engine.invoke(wrapper)!==engine) {
                    InAppAudioBar.fallback(owner,engine,reason);return
                }
                val snapshot = NativeVideoHostBridge.snapshot(wrapper,engine,original)
                if(snapshot==null) { InAppAudioBar.fallback(owner,engine,reason);return }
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
            val fixed=if(!compatibility && target===owner) NativeVideoHostBridge.fixedSize(active.snapshot) else null
            active.fixed=fixed!=null
            val actions = InAppMiniPlayer.DisplayActions(
                { NativePlaybackSession.playing(engine) },
                { toggle(active) }, { expand(active) },
                { dismissedOwner = java.lang.ref.WeakReference(owner)
                    cycle.dismiss()
                    hide("user-close") },
                { dismissedOwner=java.lang.ref.WeakReference(owner);cycle.dismiss()
                    if(hide("user-close"))InAppAudioBar.fallback(owner,engine,reason,force=true) })
            val ok = InAppMiniPlayer.mountTransferred(target,engine,actions,fixedSize=fixed) { host ->
                val previous = active.mini ?: active.original
                val ok = NativeVideoHostBridge.mount(wrapper,engine,previous,host,
                    fixedOriginal=active.snapshot.takeIf { fixed!=null })
                if (ok || NativeVideoHostBridge.bound(wrapper,engine,host)) {
                    active.mini = host
                    active.display = target
                }
                ok
            }
            if (!ok) {
                if(active.fixed && fallback(active,target,current,"fixed-bind-failed")) return
                fail(owner); if(hide("mount-failed"))InAppAudioBar.fallback(owner,engine,reason); return
            }
            InAppAudioBar.videoMounted(engine)
            cycle.mounted()
            val host = active.mini
            log("绑定同一播放器 engine=" + System.identityHashCode(engine) + " page=" + target.javaClass.simpleName +
                " backend="+(if(active.fixed) "fixed-viewport" else "native-transfer"))
            if (host != null) NativeVideoHostBridge.verify(wrapper,engine,host,"page-mini",
                { lease === active && !active.returning && active.mini === host && current() }, { ready ->
                    InAppMiniPlayer.describeTransferred(engine,"page-host-check")
                    if (!ready) {
                        if(!active.fixed || !fallback(active,target,current,"fixed-verify-failed")) {
                            fail(owner)
                            if(hide("surface-unavailable"))InAppAudioBar.fallback(owner,engine,reason)
                        }
                    }
                },fixedOriginal=active.snapshot.takeIf { active.fixed })
        } catch (e: Throwable) {
            LogUtil.error("V3 页面小窗显示失败",e)
            fail(owner)
            if(hide("mount-exception"))InAppAudioBar.fallback(owner,engine,reason)
        }
    }
    /** One fallback only, after native ownership is restored. No retry may
     * create a new overlay for a departed navigation or different engine. */
    private fun fallback(l:Lease,target:Activity,current:()->Boolean,reason:String):Boolean {
        if(lease!==l || l.returning || !current() || !alive(target) ||
            !target.hasWindowFocus() || !mayPresent(l.owner,target) ||
            NativePlaybackSession.generation()!=l.generation) return false
        if(!hide(reason,l.engine) || lease!=null ||
            !NativeVideoHostBridge.bound(l.wrapper,l.engine,l.original)) return false
        cycle.leaveNormal()
        if(!cycle.requestMini()) return false
        log("固定宿主不可用，本次导航退回 V5 reason=$reason")
        mount(l.owner,l.engine,l.wrapper,target,l.generation,l.reason,current,compatibility=true)
        return true
    }
    fun hide(reason: String,expected: Any? = null): Boolean {
        val l = lease
        if (expected != null && l != null && l.engine !== expected) return true
        if (l?.returning==true && reason !in setOf("native-exit","activity-destroy","session-replaced","native-player-launch","new-engine","background","audio-mode")) return true
        invalidatePending()
        if (l == null) return true
        val c = contract ?: return false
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
            cycle.requestNormal()
            cycle.beginRestore()
            // Old overlay must not cover the restored native renderer while
            // the new holder lays out. Keep its bookkeeping until verified.
            InAppMiniPlayer.setTransferredVisible(l.engine,false)
            NativeVideoHostBridge.verify(l.wrapper,l.engine,l.original,"normal-return",
                { lease === l && l.returning }, { ready -> finishReturn(l,ready,reason) }, original=l.snapshot)
        } else {
            lease = null
            InAppMiniPlayer.unmountTransferred(l.engine)
            if(reason !in setOf("user-close","mount-failed","surface-unavailable","mount-exception")) cycle.normal()
            log("恢复原生宿主 reason=$reason")
        }
        return true
    }
    fun beforeNativeExit(owner: Activity) {
        if (lease?.owner === owner) hide("native-exit")
        else if (pendingOwner.get() === owner) invalidatePending()
        if(dismissedOwner.get()===owner) dismissedOwner.clear()
        if(failedOwner.get()===owner) failedOwner.clear()
        if(returningOwner.get()===owner) returningOwner.clear()
        if(lease==null) cycle.normal()
    }
    fun returnedToPlayer(owner: Activity) {
        if (hasPresentation(owner)) {
            returningOwner = java.lang.ref.WeakReference(owner)
            cycle.requestNormal()
            if(pendingOwner.get()===owner) invalidatePending()
            if(lease?.owner===owner) hide("player-visible")
            else { cycle.normal(); returningOwner.clear() }
        }
        if (dismissedOwner.get() === owner) dismissedOwner.clear()
        if (failedOwner.get()===owner) failedOwner.clear()
    }
    fun onResumed(a: Activity) {
        val l = lease ?: return
        if (l.display !== a && a === l.owner) hide("original-owner-resumed")
    }
    fun onDestroyed(a: Activity) {
        if (pendingOwner.get() === a) invalidatePending()
        if (returningOwner.get() === a) { returningOwner.clear(); cycle.normal() }
        if (dismissedOwner.get() === a) { dismissedOwner.clear(); cycle.normal() }
        if (failedOwner.get()===a) { failedOwner.clear(); cycle.normal() }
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
        PlaybackTransport.user(l.engine,!NativePlaybackSession.playing(l.engine),PlaybackTransport.Reason.MINI)
    }
    private fun expand(l: Lease) {
        if (lease !== l) return
        val target = l.display ?: return
        returningOwner = java.lang.ref.WeakReference(l.owner)
        cycle.requestNormal()
        if (!hide("expand")) { returningOwner.clear(); fail(l.owner); return }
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
