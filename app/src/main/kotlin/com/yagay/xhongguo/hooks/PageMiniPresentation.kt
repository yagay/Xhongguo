package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace

/** V3 presentation only. The official adapter retains ownership of its
 * engine and queue; only the native video host changes. */
internal object PageMiniPresentation {
    private val main = Handler(Looper.getMainLooper())
    private data class Contract(val engine:NativeHostRead,val host:NativeHostRead)
    private data class Lease(val owner: Activity,val engine: Any,val wrapper: Any,
        val original: FrameLayout,val generation: Long,val reason: String,
        val snapshot: NativeVideoHostBridge.Snapshot,
        var display: Activity? = null,var mini: FrameLayout? = null,
        var fixed:Boolean=false,var returnAttempts:Int=0,
        var extra:ExtraSurfaceMiniBackend.Lease?=null)
    @Volatile private var contract: Contract? = null
    fun bindingReady()=contract!=null
    private var lease: Lease? = null
    private val cycle = VideoPresentationCoordinator.Cycle()
    private fun returning(l:Lease?)=l!=null && lease===l && cycle.returning
    private val mountTicket = PresentationTaskScope()
    private val hostReturnRetries=EpochTaskGroup(main)
    private val expansion=PageMiniHostReturn.Expansion<Lease>()
    private var deferred: (() -> Unit)? = null
    private data class Pending(val owner:java.lang.ref.WeakReference<Activity>,
        val engine:java.lang.ref.WeakReference<Any>,val generation:Long)
    private var pending:Pending?=null
    private fun pendingOwner()=pending?.owner?.get()
    private fun markPending(owner:Activity,engine:Any,generation:Long) {
        pending=Pending(java.lang.ref.WeakReference(owner),java.lang.ref.WeakReference(engine),generation)
    }
    private var dismissedOwner = java.lang.ref.WeakReference<Activity>(null)
    private var failedOwner = java.lang.ref.WeakReference<Activity>(null)
    private fun fail(owner:Activity) {
        failedOwner=java.lang.ref.WeakReference(owner)
        cycle.fail()
    }
    private var returningOwner = java.lang.ref.WeakReference<Activity>(null)
    fun navigationStarted(owner:Activity) {
        if(expansion.pending?.lease?.owner===owner)expansion.cancel()
        if (returningOwner.get() === owner) {
            returningOwner.clear()
            cycle.leaveNormal()
        } else if (cycle.state==VideoPresentationCoordinator.State.NORMAL ||
            cycle.state==VideoPresentationCoordinator.State.FAILED && failedOwner.get()!==owner)
            cycle.leaveNormal()
    }
    private fun finishReturn(l:Lease,ready:Boolean,reason:String) {
        if(lease!==l) return
        if(!ready && alive(l.owner) && NativePlaybackSession.engine()===l.engine &&
            NativePlaybackSession.generation()==l.generation &&
            NativeVideoHostBridge.bound(l.wrapper,l.engine,l.original)) {
            // Surface ownership is already back, but geometry is not. Keep
            // the baseline and try a bounded second native measurement pass.
            if(l.returnAttempts++<1) {
                VideoRenderController.recover(l.wrapper,l.engine,l.snapshot)
                verifyReturn(l,reason)
                return
            }
            failedOwner=java.lang.ref.WeakReference(l.owner)
            l.mini=null
            InAppMiniPlayer.unmountTransferred(l.engine,l)
            returningOwner.clear()
            cycle.fail()
            invalidatePending()
            log("正常视频尺寸未确认；保留原生恢复记录，下一次返回可重试 reason=$reason")
            return
        }
        if(!ready) failedOwner=java.lang.ref.WeakReference(l.owner)
        else if(failedOwner.get()===l.owner) failedOwner.clear()
        lease=null
        InAppMiniPlayer.unmountTransferred(l.engine,l)
        if(returningOwner.get()===l.owner) returningOwner.clear()
        val again=cycle.finishRestore(ready)
        FeatureTrace.route("native-mini-frame-page-return",if(ready)FeatureTrace.Stage.RESTORED else FeatureTrace.Stage.BLOCKED,
            if(ready) "normal host verified" else "normal host unconfirmed")
        log("正常视频宿主归还 ready=$ready reason=$reason next="+cycle.state)
        val request=deferred
        val expected=pending
        invalidatePending()
        if(again && request!=null && expected!=null) {
            failedOwner.clear()
            pending=expected
            val ticket=mountTicket.next()
            mountTicket.postDelayed(ticket,{
                if(pending!==expected)return@postDelayed
                pending=null
                if(expected.owner.get()!=null && expected.engine.get()===NativePlaybackSession.engine() &&
                    expected.generation==NativePlaybackSession.generation())request()
            },0L)
        }
    }
    private fun verifyReturn(l:Lease,reason:String) {
        VideoRenderController.verifyNormal(l.wrapper,l.engine,l.snapshot,
            { lease===l && returning(l) && NativePlaybackSession.generation()==l.generation },
            { ready->finishReturn(l,ready,reason) })
    }
    private fun invalidatePending() {
        mountTicket.invalidate()
        pending=null
        deferred=null
    }
    private fun cancelUncommitted() { if(lease==null && pending==null)cycle.cancelUncommitted() }
    fun hasPresentation(owner: Activity): Boolean =
        lease?.owner === owner || pendingOwner() === owner || dismissedOwner.get() === owner ||
            returningOwner.get() === owner || failedOwner.get()===owner
    fun selectedPage(owner:Activity):String?=NativeSeriesPageContract.selected(owner)
    fun originalHost(owner:Activity,engine:Any):FrameLayout? =
        lease?.takeIf { it.owner===owner && it.engine===engine }?.original
    fun hasLivePresentation(owner:Activity):Boolean =
        lease?.owner===owner || pendingOwner()===owner
    private fun mayPresent(owner:Activity,target:Activity,engine:Any):Boolean =
        PlayerVisibilityController.resolve(owner,target,engine)==PlayerVisibilityPolicy.State.HIDDEN
    private fun log(s: String) = LogUtil.info("V3 页面小窗: $s")
    @Synchronized fun install(loader:ClassLoader,pkg:String) {
        if(pkg!=TargetNames.CN_PACKAGE || contract!=null)return
        val discovered=NativeHostContractResolver.resolve(loader) ?: return
        if(NativeSeriesPageContract.discoveredPages(loader)==null)return
        contract=Contract(discovered.engineRead(),discovered.hostRead())
        log("已绑定动态宿主及外层分页合同")
    }
    private fun alive(a: Activity) = !a.isFinishing && !a.isDestroyed
    private fun valid(c: Contract,l: Lease) =
        NativeMetadataAccess.call(l.engine,"isReleased") != true &&
            c.engine.invoke(l.wrapper) === l.engine && !NativeSeriesMiniBridge.ownsEngine(l.engine)
    private fun hostReturn(c:Contract,l:Lease,mini:FrameLayout?):PageMiniHostReturn.Action {
        val observedHost=c.host.observe(l.wrapper) as? NativeHostRead.Observation.Known ?: return PageMiniHostReturn.Action.WAIT
        val observedEngine=c.engine.observe(l.wrapper) as? NativeHostRead.Observation.Known ?: return PageMiniHostReturn.Action.WAIT
        val current=observedHost.value
        val live=observedEngine.value
        val released=live?.let { NativeMetadataAccess.call(it,"isReleased") as? Boolean }
        if(mini!=null && current===mini && (live==null || released==null))return PageMiniHostReturn.Action.WAIT
        val playingDecoder=live!=null && released!=true
        return PageMiniHostReturn.decide(current,mini,l.original,playingDecoder && live===l.engine &&
            !NativeSeriesMiniBridge.ownsEngine(l.engine),playingDecoder,
            mini!=null && !NativeSeriesMiniBridge.canDetachPageHost(mini))
    }
    fun schedule(owner: Activity,engine: Any,wrapper: Any,front: () -> Activity?,
                 current: () -> Boolean,reason: String,attempt: Int = 0) {
        if (!InAppMiniPlayer.displayEnabled ||
            dismissedOwner.get() === owner || returningOwner.get() === owner) return
        if(contract==null || !NativeVideoHostBridge.available()) {
            InAppAudioBar.fallback(owner,engine,reason)
            return
        }
        val identity=NativePlaybackSession.identity(engine) ?: return
        val vid=identity.videoId ?: return
        val gen=identity.generation
        if (returning(lease)) {
            cycle.leaveNormal()
            markPending(owner,engine,gen)
            deferred={ schedule(owner,engine,wrapper,front,current,reason) }
            log("恢复期间保留新小窗请求 reason=$reason")
            return
        }
        if(!cycle.requestMini()) {
            if(failedOwner.get()===owner && !returning(lease))
                InAppAudioBar.fallback(owner,engine,reason)
            return
        }
        val ticket = mountTicket.next()
        markPending(owner,engine,gen)
        mountTicket.postDelayed(ticket,{
            if (!mountTicket.valid(ticket)) return@postDelayed
            pending=null
            if (!InAppMiniPlayer.displayEnabled ||
                PlaybackCoordinator.isAppBackground() || !current() ||
                !NativePlaybackSession.matches(engine,engine,vid,gen) ||
                !NativePlaybackSession.confirmedPlaying(engine)) { cancelUncommitted();return@postDelayed }
            val target = front() ?: run { cancelUncommitted();return@postDelayed }
            if (!alive(target) || target.packageName != owner.packageName || target.taskId != owner.taskId ||
                !target.hasWindowFocus()) {
                if (attempt < 3) schedule(owner,engine,wrapper,front,current,reason,attempt+1)
                else cancelUncommitted()
                return@postDelayed
            }
            if (!mayPresent(owner,target,engine)) {
                cycle.normal()
                log("可见性未确认离开播放器，取消过期小窗请求")
                return@postDelayed
            }
            if(UiWorkBudget.busy()) { schedule(owner,engine,wrapper,front,current,reason,attempt);return@postDelayed }
            mount(owner,engine,wrapper,target,gen,reason,current)
        },maxOf(if (attempt == 0) 240L else 300L,UiWorkBudget.delay()))
    }
    /** Release the exact extra-output lease, then continue only if no
     * newer page or playback request superseded the retirement. */
    private fun retireExtra(l:Lease,extra:ExtraSurfaceMiniBackend.Lease,reset:Boolean,
                            continuation:(()->Unit)?=null) {
        if(lease!==l || l.extra!==extra)return
        l.extra=null
        val host=l.mini
        l.mini=null;l.display=null
        lease=null
        val ticket=mountTicket.next()
        if(reset)cycle.normal()
        if(continuation!=null)markPending(l.owner,l.engine,l.generation)
        // Always start SDK retirement before removing the TextureView.
        extra.close {
            main.post {
                if(!mountTicket.valid(ticket))return@post
                pending=null
                if(lease==null && NativePlaybackSession.generation()==l.generation &&
                    NativePlaybackSession.engine()===l.engine)continuation?.invoke()
            }
        }
        InAppMiniPlayer.unmountTransferred(l.engine,l,host)
    }
    private fun mount(owner: Activity,engine: Any,wrapper: Any,target: Activity,gen: Long,reason: String,
                      current:()->Boolean,allowExtra:Boolean=true,placement:InAppMiniPlayer.Placement?=null) {
        val c = contract ?: return
        if (!VideoPresentationCoordinator.authorizeVideo(engine,false) || !mayPresent(owner,target,engine)) { cancelUncommitted();return }
        try {
            val old = lease
            if (old != null && (old.engine !== engine || old.wrapper !== wrapper || old.owner !== owner ||
                old.generation!=gen)) {
                hide("new-page-session")
                if (lease != null) return
            }
            if(!cycle.requestMini())return
            val active = lease ?: run {
                val original = c.host.invoke(wrapper) as? FrameLayout
                if(original==null || !original.isAttachedToWindow || c.engine.invoke(wrapper)!==engine) {
                    InAppAudioBar.fallback(owner,engine,reason);return
                }
                val snapshot = NativeVideoHostBridge.snapshot(wrapper,engine,original)
                if(snapshot==null) { cancelUncommitted();InAppAudioBar.fallback(owner,engine,reason);return }
                Lease(owner,engine,wrapper,original,gen,reason,snapshot).also { lease = it }
            }
            if(returning(active) || returningOwner.get()===owner)return
            if(!InAppMiniPlayer.mayMount(active)) {
                // Do not prepare an extra renderer or mutate a host while
                // another adapter still owns the display.
                if(old!==active)lease=null
                InAppAudioBar.fallback(owner,engine,"display-owned")
                return
            }
            if (!valid(c,active)) { hide("owner-invalid"); return }
            if(active.extra!=null) {
                if(active.display===target && active.mini?.isAttachedToWindow==true) return
                val extra=active.extra ?: return
                val oldPlacement=InAppMiniPlayer.placement(active)
                retireExtra(active,extra,true) {
                    if(current() && alive(target) && mayPresent(owner,target,engine))
                        mount(owner,engine,wrapper,target,gen,reason,current,false,oldPlacement)
                }
                return
            }
            if (active.mini != null && c.host.invoke(wrapper) !== active.mini) {
                hide("native-owner-changed")
                return
            }
            if (active.display === target && active.mini?.isAttachedToWindow == true) return
            if(active.mini!=null) {
                val previousPlacement=InAppMiniPlayer.placement(active)
                hide("replace-page-display",active.engine,retry=true) {
                    if(lease==null && pending==null && current() && alive(target) &&
                        dismissedOwner.get()!==owner && returningOwner.get()!==owner &&
                        NativePlaybackSession.generation()==gen && mayPresent(owner,target,engine)) {
                        cycle.leaveNormal()
                        mount(owner,engine,wrapper,target,gen,reason,current,allowExtra,previousPlacement)
                    }
                }
                return
            }
            val actions = InAppMiniPlayer.DisplayActions(
                { NativePlaybackSession.playing(engine) },
                { toggle(active) }, { expand(active) },
                { if(lease===active) {
                    dismissedOwner = java.lang.ref.WeakReference(owner)
                    cycle.dismiss()
                    hide("user-close",engine)
                } },
                { if(lease===active) {
                    dismissedOwner=java.lang.ref.WeakReference(owner);cycle.dismiss()
                    hide("user-close",engine,retry=true) {
                        if(dismissedOwner.get()===owner && NativePlaybackSession.engine()===engine &&
                            NativePlaybackSession.generation()==gen)InAppAudioBar.fallback(owner,engine,reason,force=true)
                    }
                } })
            // Same-Activity only: primary host remains native-owned. If the
            // renderer cannot sustain extra frames, retire this lease before
            // attempting the existing one-decoder transfer backend.
            if(allowExtra && active.mini==null && (target!==owner || active.snapshot.renderer?.type?.let { android.view.TextureView::class.java.isAssignableFrom(it) }!=true))
                log("额外渲染跳过 reason="+(if(target!==owner)"cross-activity" else "non-texture-renderer"))
            if(allowExtra && target===owner && active.mini==null &&
                active.snapshot.renderer?.type?.let { android.view.TextureView::class.java.isAssignableFrom(it) }==true) {
                fun stillCurrent()=lease===active && !returning(active) && current() &&
                    NativePlaybackSession.generation()==gen &&
                    NativeVideoHostBridge.bound(wrapper,engine,active.original) &&
                    active.original.isAttachedToWindow
                val extra=ExtraSurfaceMiniBackend.prepare(engine,{ stillCurrent() },{
                    if(stillCurrent()) {
                        cycle.mounted()
                        InAppAudioBar.videoMounted(engine)
                    }
                },{ failure ->
                    if(lease===active) {
                        val previous=active.extra
                        val retry=stillCurrent() && mayPresent(owner,target,engine)
                        val oldPlacement=InAppMiniPlayer.placement(active)
                        if(previous!=null)retireExtra(active,previous,true) {
                            if(retry && current() && alive(target) && mayPresent(owner,target,engine)) {
                                if(failure=="native-handoff")InAppAudioBar.fallback(owner,engine,failure)
                                else mount(owner,engine,wrapper,target,gen,reason,current,false,oldPlacement)
                            }
                        }
                        log("额外渲染降级 reason=$failure")
                    }
                })
                if(extra!=null) {
                    active.extra=extra
                    val shown=InAppMiniPlayer.mountTransferred(target,engine,active,actions,placement=placement,
                        rollback={ extra.close(); true }) { host ->
                        active.mini=host;active.display=target
                        extra.mount(host)
                    }
                    if(shown) {
                        log("采用官方额外 Surface，保留原生宿主")
                        return
                    }
                    retireExtra(active,extra,true) {
                        if(current() && alive(target) && mayPresent(owner,target,engine)) {
                            cycle.leaveNormal()
                            mount(owner,engine,wrapper,target,gen,reason,current,false,placement)
                        }
                    }
                    return
                }
            }
            if(!ExtraSurfaceMiniBackend.permitsHostTransfer(engine)) {
                if(lease===active && active.mini==null)lease=null
                cancelUncommitted()
                InAppAudioBar.fallback(owner,engine,"extra-output-retiring")
                return
            }
            val plan=VideoRenderController.plan(active.snapshot,engine,target)
            if(plan.requiresFixed && plan.fixedSize==null) {
                fail(owner);hide("mount-failed");InAppAudioBar.fallback(owner,engine,reason);return
            }
            val fixed=plan.fixedSize
            active.fixed=fixed!=null
            val ok = InAppMiniPlayer.mountTransferred(target,engine,active,actions,fixedSize=fixed,placement=placement,
                rollback={ host ->
                    when(hostReturn(c,active,host)) {
                        PageMiniHostReturn.Action.DETACH,PageMiniHostReturn.Action.REPAIR -> true
                        PageMiniHostReturn.Action.WAIT -> {
                            active.mini=host;active.display=target;false
                        }
                        PageMiniHostReturn.Action.TRANSFER -> {
                            active.mini=host;active.display=target
                            VideoRenderController.restore(wrapper,engine,host,active.snapshot,
                                current={lease===active && hostReturn(c,active,host)==PageMiniHostReturn.Action.TRANSFER},
                                detached={hostReturn(c,active,host).canDetach})
                        }
                    }
                }) { host ->
                val previous = active.mini ?: active.original
                val ok=VideoRenderController.mount(active,wrapper,engine,previous,host,active.snapshot,plan,
                    current={lease===active && !returning(active) && current() && valid(c,active) &&
                        NativePlaybackSession.generation()==gen})
                if (ok || NativeVideoHostBridge.bound(wrapper,engine,host)) {
                    active.mini = host
                    active.display = target
                }
                ok
            }
            if (!ok) {
                fail(owner); if(hide("mount-failed"))InAppAudioBar.fallback(owner,engine,reason); return
            }
            val host=active.mini
            log("绑定同一播放器 engine="+System.identityHashCode(engine)+" page="+target.javaClass.simpleName+
                " backend="+(if(active.fixed)"fixed-viewport" else "native-transfer"))
            VideoRenderController.mountedMini(cycle,wrapper,engine,host,"page-mini",plan,active.snapshot,
                { lease===active && !returning(active) && active.mini===host && current() }) {
                fail(owner)
                if(hide("surface-unavailable"))InAppAudioBar.fallback(owner,engine,reason)
            }
        } catch (e: Throwable) {
            LogUtil.error("V3 页面小窗显示失败",e)
            fail(owner)
            if(hide("mount-exception"))InAppAudioBar.fallback(owner,engine,reason)
        }
    }
    fun hide(reason: String,expected: Any? = null): Boolean = hide(reason,expected,retry=true)

    private fun hide(reason:String,expected:Any?,retry:Boolean,
                     expandRequest:PageMiniHostReturn.Expansion.Request<Lease>?=null,afterDetach:(()->Unit)?=null):Boolean {
        val l = lease
        if(expected!=null && ((l!=null && l.engine!==expected) ||
            (l==null && pending?.engine?.get()!==expected)))return true
        if(expandRequest!=null && expansion.pending!==expandRequest)return false
        if(PresentationExitPolicy.interruptsReturn(reason) || reason=="user-close")expansion.cancel()
        if(returning(l) && !PresentationExitPolicy.interruptsReturn(reason))return true
        invalidatePending()
        if (l == null) { cancelUncommitted();return true }
        val c = contract ?: return false
        l.extra?.let { extra ->
            retireExtra(l,extra,reason!="user-close",afterDetach)
            if(lease!=null)return false
            if(returningOwner.get()===l.owner)returningOwner.clear()
            log("额外 Surface 窗口关闭，等待渲染资源退役 reason=$reason")
            return true
        }
        val mini=l.mini
        val restored = runCatching {
            when(hostReturn(c,l,mini)) {
                PageMiniHostReturn.Action.TRANSFER -> VideoRenderController.restore(l.wrapper,l.engine,mini,l.snapshot,
                    current={lease===l && hostReturn(c,l,mini)==PageMiniHostReturn.Action.TRANSFER},
                    detached={hostReturn(c,l,mini).canDetach})
                PageMiniHostReturn.Action.REPAIR -> {
                    VideoRenderController.recover(l.wrapper,l.engine,l.snapshot)
                    hostReturn(c,l,mini).canDetach
                }
                PageMiniHostReturn.Action.DETACH -> true
                PageMiniHostReturn.Action.WAIT -> false
            }
        }.onFailure { LogUtil.error("V3 页面小窗恢复宿主失败",it) }.getOrDefault(false)
        if(lease!==l)return lease==null && pending==null
        if (!restored) {
            if(retry) {
                hostReturnRetries.cancel()
                for(delay in longArrayOf(120L,350L,1000L))hostReturnRetries.postDelayed({
                    if(lease===l && !hide(reason,l.engine,retry=false,afterDetach=afterDetach,expandRequest=expandRequest) &&
                        delay==1000L && expandRequest!=null && expansion.finish(expandRequest)) {
                        if(returningOwner.get()===l.owner)returningOwner.clear()
                        FeatureTrace.route("native-mini-frame-page-return",FeatureTrace.Stage.BLOCKED,"expand waiting for native host release")
                    }
                },delay)
            }
            log("恢复未确认，保留现有宿主 reason=$reason")
            return false
        }
        hostReturnRetries.cancel()
        val verifyReturn = reason in setOf("player-visible","original-owner-resumed","expand","home-tab") &&
            NativeVideoHostBridge.bound(l.wrapper,l.engine,l.original)
        if (verifyReturn) {
            cycle.requestNormal()
            cycle.beginRestore()
            // Old overlay must not cover the restored native renderer while
            // the new holder lays out. Keep its bookkeeping until verified.
            InAppMiniPlayer.setTransferredVisible(l.engine,l,false)
            l.returnAttempts=0
            if(lease===l)afterDetach?.invoke()
            if(returning(l))verifyReturn(l,reason)
        } else {
            lease = null
            InAppMiniPlayer.unmountTransferred(l.engine,l,mini)
            if(returningOwner.get()===l.owner)returningOwner.clear()
            if(reason !in setOf("user-close","mount-failed","surface-unavailable","mount-exception")) cycle.normal()
            log("恢复原生宿主 reason=$reason")
            if(lease==null && pending==null)afterDetach?.invoke()
        }
        return true
    }
    fun beforeNativeExit(owner: Activity) {
        if (lease?.owner === owner) hide("native-exit")
        else if (pendingOwner() === owner) invalidatePending()
        if(dismissedOwner.get()===owner) dismissedOwner.clear()
        if(failedOwner.get()===owner) failedOwner.clear()
        if(returningOwner.get()===owner) returningOwner.clear()
        if(lease==null) cycle.normal()
    }
    fun returnedToPlayer(owner: Activity) {
        if (hasPresentation(owner)) {
            returningOwner = java.lang.ref.WeakReference(owner)
            cycle.requestNormal()
            if(pendingOwner()===owner) invalidatePending()
            if(lease?.owner===owner) hide("player-visible")
            else { cycle.normal(); returningOwner.clear() }
        }
        if (dismissedOwner.get() === owner) dismissedOwner.clear()
        if (failedOwner.get()===owner && lease?.owner!==owner) failedOwner.clear()
    }
    fun onResumed(a: Activity) {
        val l = lease ?: return
        if(a===l.owner && (l.display!==a || failedOwner.get()===a) &&
            PlayerVisibilityController.resolve(l.owner,a,l.engine)==PlayerVisibilityPolicy.State.NORMAL)
            hide("original-owner-resumed")
    }
    fun onDestroyed(a: Activity) {
        expansion.pending?.lease?.let { pendingLease->
            if(a===pendingLease.owner || a===pendingLease.display)expansion.cancel()
        }
        if (pendingOwner() === a) invalidatePending()
        val hadMarker=returningOwner.get()===a || dismissedOwner.get()===a || failedOwner.get()===a
        if (returningOwner.get() === a) returningOwner.clear()
        if (dismissedOwner.get() === a) dismissedOwner.clear()
        if (failedOwner.get()===a) failedOwner.clear()
        val l = lease
        if(l==null) {
            if(hadMarker)cycle.normal()
            return
        }
        if (l.display === a || l.owner === a) hide("activity-destroy")
    }
    fun onEngine(engine: Any,action: String,owner: Activity?) {
        val queued=pending
        if(queued!=null && ((action=="play" &&
            (queued.engine.get()!==engine || queued.generation!=NativePlaybackSession.generation() ||
                (owner!=null && queued.owner.get()!==owner))) ||
            ((action=="stop" || action.startsWith("release")) && queued.engine.get()===engine))) {
            invalidatePending()
            if(lease==null)cycle.normal()
        }
        val l = lease ?: return
        if (action == "play" && (l.engine !== engine || owner != null && owner !== l.owner ||
                NativePlaybackSession.generation()!=l.generation))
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
        val request=expansion.begin(l) ?: return
        returningOwner = java.lang.ref.WeakReference(l.owner)
        cycle.requestNormal()
        hide("expand",l.engine,retry=true,afterDetach={
            if(expansion.finish(request) && alive(l.owner) && alive(target) &&
                NativePlaybackSession.engine()===l.engine && NativePlaybackSession.generation()==l.generation) {
                openExpandedPage(l,target)
            }
        },expandRequest=request)
    }

    private fun openExpandedPage(l:Lease,target:Activity) {
        if (target === l.owner) {
            when (NativeBusinessResolver.knownPage(l.owner.javaClass)) {
                NativeBusinessResolver.Page.FEED -> runCatching { InAppMiniPlayer.openHomeTab?.invoke(l.owner) }
                    .onFailure { LogUtil.error("V3 小窗返回首页播放失败",it) }
                NativeBusinessResolver.Page.SERIES -> runCatching {
                    if (selectedPage(l.owner) == "page_series_detail") l.owner.onBackPressed()
                }.onFailure { LogUtil.error("V3 小窗返回详情播放页失败",it) }
                else -> Unit
            }
        } else if (target.taskId == l.owner.taskId) runCatching {
            target.startActivity(Intent(target,l.owner.javaClass).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
        }.onFailure { LogUtil.error("V3 小窗返回播放页失败",it) }
    }
}
