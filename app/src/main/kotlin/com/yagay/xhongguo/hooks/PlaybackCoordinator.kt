package com.yagay.xhongguo.hooks

/**
 * Thread-safe, pure policy for all module-owned playback recovery.
 * Native playback remains owned by TTVideoEngine. No Android or Hook calls here.
 */
internal class PlaybackGate {
    enum class Blocker { FOCUS, CALL, EXTERNAL, HOLD }
    private val blockers = java.util.EnumSet.noneOf(Blocker::class.java)
    private var userEpoch = 0L
    @Synchronized fun set(reason: Blocker, active: Boolean) {
        if (active) blockers.add(reason) else blockers.remove(reason)
    }
    @Synchronized fun blocked(): Boolean = blockers.isNotEmpty()
    @Synchronized fun hardBlocked(): Boolean = blockers.any { it != Blocker.HOLD }
    @Synchronized fun userAction(): Long = ++userEpoch
    @Synchronized fun epoch(): Long = userEpoch
    @Synchronized fun reset() { blockers.clear(); ++userEpoch }
    @Synchronized fun description(): String = blockers.joinToString(",")
}
internal object PlaybackCoordinator {
    val gate = PlaybackGate()

    enum class PauseLayer { ENGINE, WRAPPER, VIDEO_CONTEXT, CONTROLLER }
    enum class PauseDecision { ALLOW, IN_APP, MINI, BACKGROUND }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var lifecycleEpoch = 0L
    private var backgroundProbe:Runnable?=null
    private fun cancelBackgroundProbe() {
        backgroundProbe?.let { main.removeCallbacks(it) }
        backgroundProbe=null
    }
    @Volatile private var appBackground = false
    fun isAppBackground() = appBackground
    private var lastDecision: String? = null
    @Volatile private var protectUnknownPause=true
    @Volatile private var protectUnknownStop=false
    fun configureStopPolicy(pause:Boolean,stop:Boolean) {
        if(protectUnknownPause==pause && protectUnknownStop==stop)return
        protectUnknownPause=pause;protectUnknownStop=stop
        com.yagay.xhongguo.LogUtil.info("统一停止许可: defaultPause=$pause defaultStop=$stop")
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
        NativeTransitionContext.matches(candidate) || InAppPlaybackContinuity.isNativeBusinessPause() ||
            InAppPlaybackContinuity.isHandoffPause(candidate)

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
        if(transition || transport || audio || cleanup || gesture || operation==PlaybackStopPolicy.Operation.RELEASE) {
            val reason=when {
                cleanup || operation==PlaybackStopPolicy.Operation.RELEASE -> PlaybackStopPolicy.Reason.CLEANUP
                transition -> PlaybackStopPolicy.Reason.TRANSITION
                transport -> PlaybackStopPolicy.Reason.TRANSPORT
                audio -> PlaybackStopPolicy.Reason.AUDIO
                else -> PlaybackStopPolicy.Reason.USER_GESTURE
            }
            reportPermission(layer,operation,engine,reason,false)
            return PauseDecision.ALLOW
        }
        val evidence=PlaybackStopPolicy.Evidence(operation,
            InAppPlaybackContinuity.enabled,
            verified && InAppPlaybackContinuity.canProtectCurrent(engine),!appBackground,
            transition,transport,audio,cleanup,gesture,lifecycle,protectUnknownPause,protectUnknownStop)
        val permission=PlaybackStopPolicy.decide(evidence)
        if(permission.protect && FeatureFaultGuard.test("continuity-pause") {
            InAppPlaybackContinuity.keepLifecyclePause(engine,
                permission.reason==PlaybackStopPolicy.Reason.DEFAULT_PROTECTION,operation,lifecycle,stack)
        }) {
            reportPermission(layer,operation,engine,permission.reason,true)
            return PauseDecision.IN_APP
        }
        // Background remains a separate user-controlled setting. Never apply
        // experimental stop suppression to the background backend.
        if(operation==PlaybackStopPolicy.Operation.PAUSE && FeatureFaultGuard.test("background-pause") {
            when(layer) {
                PauseLayer.ENGINE,PauseLayer.WRAPPER -> engine!=null && SystemMediaBridge.shouldSuppressBackgroundEnginePause(engine,stack)
                PauseLayer.VIDEO_CONTEXT,PauseLayer.CONTROLLER -> SystemMediaBridge.shouldSuppressLifecyclePause(candidate,stack)
            }
        }) {
            reportPermission(layer,operation,engine,PlaybackStopPolicy.Reason.BACKGROUND,true)
            return PauseDecision.BACKGROUND
        }
        reportPermission(layer,operation,engine,permission.reason,false)
        return PauseDecision.ALLOW
    }
    fun protectPause(candidate:Any?,layer:PauseLayer,verifiedEngine:Any?=null,call:PauseCallEvidence?=null):Boolean =
        decidePause(candidate,layer,verifiedEngine,call=call)!=PauseDecision.ALLOW
    fun protectStop(candidate:Any?):Boolean =
        decidePause(candidate,PauseLayer.ENGINE,candidate,PlaybackStopPolicy.Operation.STOP)!=PauseDecision.ALLOW

    /** Activity.onPause alone does not prove background. Match the existing
     * backend's process importance test, and discard stale navigation probes. */
    fun onActivityPaused(activity: android.app.Activity?) {
        if (activity == null || !continuityRequested()) return
        cancelBackgroundProbe()
        val epoch=++lifecycleEpoch
        val task=Runnable {
            backgroundProbe=null
            if(epoch!=lifecycleEpoch || !continuityRequested())return@Runnable
            val importance=LifecycleEvidence.importance()
            if(LifecycleEvidence.processHidden(importance)) {
                onBackgroundConfirmed()
                FeatureFaultGuard.run("lifecycle-series-evidence") {
                    BackgroundSeriesTransitionGuard.onProcessEvidence(activity,importance)
                }
                FeatureFaultGuard.run("lifecycle-media-background") {
                    SystemMediaBridge.onConfirmedBackground(activity,importance)
                }
            }
        }
        backgroundProbe=task
        main.postDelayed(task,500L)
    }
    fun onBackgroundConfirmed() {
        if (appBackground) return
        appBackground = true
        InAppPlaybackContinuity.onProcessBackground(SystemMediaBridge.enabled)
        com.yagay.xhongguo.LogUtil.info("统一播放状态: 真实后台；后台模式=" + SystemMediaBridge.enabled)
    }
    fun onActivityResumed(preserveBackground: Boolean) {
        if (preserveBackground) return
        ++lifecycleEpoch
        cancelBackgroundProbe()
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
        engine != null && engine === expected && epoch >= 0 &&
            NativePlaybackSession.generation() == epoch &&
            NativePlaybackSession.videoId(engine) == video &&
            NativeMetadataAccess.call(engine, "isReleased") != true
}
