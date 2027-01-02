package com.yagay.xhongguo.hooks

/**
 * Thread-safe, pure policy for all module-owned playback recovery.
 * Native playback remains owned by TTVideoEngine. No Android or Hook calls here.
 */
internal class PlaybackGate {
    enum class Blocker { FOCUS, CALL, EXTERNAL, HOLD }
    data class Snapshot(val blockers:Set<Blocker>,val userEpoch:Long)
    @Volatile private var state=Snapshot(emptySet(),0L)
    fun snapshot()=state
    @Synchronized fun set(reason: Blocker, active: Boolean) {
        val before=state
        if((reason in before.blockers)==active)return
        state=before.copy(blockers=if(active)before.blockers+reason else before.blockers-reason)
    }
    fun isSet(reason:Blocker)=reason in state.blockers
    fun blocked(): Boolean = state.blockers.isNotEmpty()
    fun hardBlocked(): Boolean = state.blockers.any { it != Blocker.HOLD }
    @Synchronized fun userAction(): Long {
        state=state.copy(userEpoch=state.userEpoch+1)
        return state.userEpoch
    }
    fun epoch(): Long = state.userEpoch
    @Synchronized fun reset() { state=Snapshot(emptySet(),state.userEpoch+1) }
    fun description(): String = Blocker.entries.filter { it in state.blockers }.joinToString(",")

}
internal object PlaybackCoordinator {
    val gate = PlaybackGate()

    enum class PauseLayer { ENGINE, WRAPPER, VIDEO_CONTEXT, CONTROLLER }
    enum class PauseDecision { ALLOW, IN_APP, MINI, BACKGROUND }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val backgroundTasks=EpochTaskGroup(main)
    @Volatile private var appBackground = false
    fun isAppBackground() = appBackground
    private var lastDecision: String? = null
    @Volatile private var protectUnknownPause=true
    @Volatile private var protectUnknownStop=false
    fun configureStopPolicy(pause:Boolean,stop:Boolean) {
        if(protectUnknownPause==pause && protectUnknownStop==stop)return
        protectUnknownPause=pause;protectUnknownStop=stop
        com.yagay.xhongguo.LogUtil.info("统一停止许可: verifiedNavigationPause=$pause verifiedNavigationStop=$stop")
    }
    private fun reportPermission(layer:PauseLayer,operation:PlaybackStopPolicy.Operation,
                                 engine:Any?,reason:PlaybackStopPolicy.Reason,protect:Boolean) {
        val signature="$operation/$layer/$reason/$protect/"+System.identityHashCode(engine)
        if(signature!=lastDecision) {
            lastDecision=signature
            com.yagay.xhongguo.LogUtil.info("统一停止许可: $signature generation="+NativePlaybackSession.generation())
        }
    }

    /** The mode switches are independent, but ownership and pause arbitration are not. */
    fun continuityRequested() = InAppPlaybackContinuity.enabled || SystemMediaBridge.enabled

    fun isTransitionPause(candidate: Any?): Boolean =
        NativeTransitionContext.matches(candidate) || InAppPlaybackContinuity.isNativeBusinessPause()

    /** All native pause and stop entry points share one permission decision.
     * UI navigation hooks only establish presentation/ownership evidence. */
    fun decidePause(candidate: Any?, layer: PauseLayer, verifiedEngine: Any? = null,
                    operation:PlaybackStopPolicy.Operation=PlaybackStopPolicy.Operation.PAUSE,
                    call:PauseCallEvidence?=null): PauseDecision {
        if (candidate == null || !continuityRequested())return PauseDecision.ALLOW
        val engine=verifiedEngine ?: if(layer==PauseLayer.ENGINE)candidate
            else NativePlaybackSession.boundEngine(candidate)
        // Exact native old-engine transaction: never protect its normal
        // reset, and never mistake it for a user pause. No stack walk needed.
        if(NativeTransitionContext.matches(engine)) {
            reportPermission(layer,operation,engine,PlaybackStopPolicy.Reason.TRANSITION,false)
            return PauseDecision.ALLOW
        }
        val transport=PlaybackTransport.inProgress() || SystemMediaBridge.userTransportActive()
        if(transport) {
            reportPermission(layer,operation,engine,PlaybackStopPolicy.Reason.TRANSPORT,false)
            return PauseDecision.ALLOW
        }
        val stack=call?.stack ?: Thread.currentThread().stackTrace
        if(SeriesExitContext.allows(engine,stack)) {
            reportPermission(layer,operation,engine,PlaybackStopPolicy.Reason.TRANSITION,false)
            com.yagay.xhongguo.LogUtil.info("全集返回: 放行原生 "+operation+" layer="+layer)
            return PauseDecision.ALLOW
        }
        val transition=isTransitionPause(engine) || PlaybackStopPolicy.episodeSelection(stack)
        val audio=AudioFocusCoordinator.blocksPauseProtection(stack) || !permitsAutomaticPlayback()
        val cleanup=PlaybackStopPolicy.cleanup(stack,operation)
        val lifecycle=InAppPlaybackContinuity.lifecycleStack(engine,operation,stack)
        val gesture=PlaybackStopPolicy.userGesture(stack) && !lifecycle
        val verified=NativePlaybackSession.confirmedPlaying(engine)
        // A synchronous click without navigation evidence may be the native
        // play/pause control. Fail open rather than trap the user in playback.
        // Record intent before calling the engine so recovery cannot undo it.
        if(gesture && verified && !transition && !transport && !audio && !cleanup &&
            layer==PauseLayer.ENGINE && !appBackground)
            AudioFocusCoordinator.userPaused()
        val mandatory=PlaybackStopPolicy.hardReason(operation,cleanup,transition,transport,audio,gesture,lifecycle)
        if(mandatory!=null) {
            if(mandatory==PlaybackStopPolicy.Reason.USER_GESTURE)
                SystemMediaBridge.retireUnclassifiedPause(engine)
            reportPermission(layer,operation,engine,mandatory,false)
            return PauseDecision.ALLOW
        }
        if(!appBackground && verified && engine!=null && protectUnknownPause &&
            (layer==PauseLayer.WRAPPER || layer==PauseLayer.ENGINE) &&
            PlaybackStopPolicy.catalogExpansion(operation,stack) &&
            InAppPlaybackContinuity.canProtectCurrent(engine,verified) && !AudioFocusCoordinator.interrupted()) {
            val owner=NativePlaybackSession.owner()
            if(owner!=null && NativeBusinessResolver.knownPage(owner.javaClass)==NativeBusinessResolver.Page.SERIES &&
                NativePlaybackSession.currentFor(owner)===engine) {
                reportPermission(layer,operation,engine,PlaybackStopPolicy.Reason.LIFECYCLE,true)
                com.yagay.xhongguo.LogUtil.info("持续播放: 选集面板展开动画暂停已拦截 layer="+layer)
                return PauseDecision.IN_APP
            }
        }
        val evidence=PlaybackStopPolicy.Evidence(operation,
            InAppPlaybackContinuity.enabled,
            InAppPlaybackContinuity.canProtectCurrent(engine,verified),!appBackground,
            transition,transport,audio,cleanup,gesture,lifecycle,protectUnknownPause,protectUnknownStop,
            navigationLease=InAppPlaybackContinuity.hasNavigationLease(engine))
        val permission=PlaybackStopPolicy.decide(evidence)
        val context=PauseDecisionContext(evidence,permission,NativePlaybackSession.generation())
        val result=PauseArbitration.choose(false,
            inApp={permission.protect && FeatureFaultGuard.test("continuity-pause") {
                InAppPlaybackContinuity.keepLifecyclePause(engine,
                    context)
            }},
            mini={false}, // Mini and audio presentation now share the in-app permission.
            background={FeatureFaultGuard.test("background-pause") {
                SystemMediaBridge.shouldSuppressBackgroundPause(candidate,engine,layer,operation,stack,lifecycle,verified)
            }})
        val decision=when(result) {
            PauseArbitration.Result.IN_APP,PauseArbitration.Result.MINI->PauseDecision.IN_APP
            PauseArbitration.Result.BACKGROUND->PauseDecision.BACKGROUND
            PauseArbitration.Result.ALLOW->PauseDecision.ALLOW
        }
        if(decision==PauseDecision.ALLOW && layer==PauseLayer.ENGINE &&
            operation==PlaybackStopPolicy.Operation.PAUSE && !lifecycle &&
            !SystemMediaBridge.isDeferredBackgroundPause(engine,stack))
            SystemMediaBridge.retireUnclassifiedPause(engine)
        reportPermission(layer,operation,engine,
            if(decision==PauseDecision.BACKGROUND)PlaybackStopPolicy.Reason.BACKGROUND else permission.reason,
            decision!=PauseDecision.ALLOW)
        return decision
    }
    fun protectPause(candidate:Any?,layer:PauseLayer,verifiedEngine:Any?=null,call:PauseCallEvidence?=null):Boolean =
        decidePause(candidate,layer,verifiedEngine,call=call)!=PauseDecision.ALLOW
    fun protectStop(candidate:Any?):Boolean =
        decidePause(candidate,PauseLayer.ENGINE,candidate,PlaybackStopPolicy.Operation.STOP)!=PauseDecision.ALLOW

    /** Activity pause grants only provisional pause protection. Confirm task
     * visibility independently, including when the launcher animation runs
     * longer than the original single 500ms probe. */
    private var departure=java.lang.ref.WeakReference<android.app.Activity>(null)
    private fun probeBackground(activity:android.app.Activity) {
        if(departure.get()!==activity || !continuityRequested() ||
            SeriesExitContext.finishing(activity) || activity.isDestroyed)return
        val evidence=LifecycleEvidence.snapshot(activity)
        if(!evidence.hidden && !(LifecycleEvidence.processHidden(evidence.importance) && !evidence.focused))return
        backgroundTasks.cancel()
        onBackgroundConfirmed()
        FeatureFaultGuard.run("lifecycle-series-evidence") {
            BackgroundSeriesTransitionGuard.onProcessEvidence(activity,evidence)
        }
        FeatureFaultGuard.run("lifecycle-media-background") {
            SystemMediaBridge.onConfirmedBackground(activity,evidence.importance)
        }
    }
    private fun scheduleBackground(activity:android.app.Activity,delays:LongArray) {
        val owner=java.lang.ref.WeakReference(activity)
        for(delay in delays)backgroundTasks.postDelayed({
            owner.get()?.let(::probeBackground)
        },delay)
    }
    fun onActivityPaused(activity:android.app.Activity?) {
        if(activity==null || !continuityRequested())return
        backgroundTasks.cancel()
        departure.clear()
        if(SeriesExitContext.finishing(activity))return
        departure=java.lang.ref.WeakReference(activity)
        scheduleBackground(activity,longArrayOf(250L,500L,900L,1400L,2200L,3200L))
    }
    fun onActivityStopped(activity:android.app.Activity?) {
        if(activity==null || departure.get()!==activity || appBackground)return
        probeBackground(activity)
        if(!appBackground)scheduleBackground(activity,longArrayOf(150L,350L,800L))
    }
    fun onActivityDestroyed(activity:android.app.Activity?) {
        if(activity!=null && departure.get()===activity) {
            departure.clear()
            backgroundTasks.cancel()
        }
    }
    fun onBackgroundConfirmed() {
        if (appBackground) return
        appBackground = true
        InAppPlaybackContinuity.onProcessBackground(SystemMediaBridge.enabled)
        com.yagay.xhongguo.LogUtil.info("统一播放状态: 真实后台；后台模式=" + SystemMediaBridge.enabled)
    }
    fun onActivityResumed(preserveBackground: Boolean) {
        if (preserveBackground) return
        backgroundTasks.cancel()
        departure.clear()
        if (appBackground) {
            appBackground = false
            InAppPlaybackContinuity.onProcessForeground()
            com.yagay.xhongguo.LogUtil.info("统一播放状态: 返回应用前台")
        }
    }
    fun onConfirmedReplacement(previous: Any?, owner: android.app.Activity?, next: Any,
                               nextOwner: android.app.Activity?, previousVideoId: String?) {
        if (!continuityRequested()) return
        InAppPlaybackContinuity.onConfirmedReplacement(previous,owner,next,nextOwner,previousVideoId)
    }
    fun onAudioInterruption() {
        InAppPlaybackContinuity.cancelAudioRecovery()
    }
    fun permitsAutomaticPlayback(): Boolean = !gate.blocked()
    fun sameSession(engine: Any?, expected: Any?, video: String?, epoch: Long): Boolean =
        NativePlaybackSession.matches(engine,expected,video,epoch)
}
