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
    @Volatile private var appBackground = false
    fun isAppBackground() = appBackground
    private var lastDecision: String? = null

    /** The mode switches are independent, but ownership and pause arbitration are not. */
    fun continuityRequested() = InAppPlaybackContinuity.enabled || SystemMediaBridge.enabled

    fun isTransitionPause(candidate: Any?): Boolean =
        InAppPlaybackContinuity.isNativeBusinessPause() ||
            InAppPlaybackContinuity.isHandoffPause(candidate)

    /** All pause entry points use the same priority. Feature providers only
     * supply evidence for their mode; they do not override an explicit stop. */
    fun decidePause(candidate: Any?, layer: PauseLayer, verifiedEngine: Any? = null): PauseDecision {
        if (candidate == null || !continuityRequested() && !InAppMiniPlayer.enabled)
            return PauseDecision.ALLOW
        val engine = verifiedEngine ?: if (layer == PauseLayer.ENGINE) candidate
            else NativePlaybackSession.boundEngine(candidate)
        val stack = Thread.currentThread().stackTrace
        val explicit = isTransitionPause(engine) || SystemMediaBridge.userTransportActive() ||
            AudioFocusCoordinator.blocksPauseProtection() || !permitsAutomaticPlayback() ||
            stack.any { f ->
                f.methodName in setOf("onCompletion","onError","release","releaseAsync","stop","playNext") ||
                    f.methodName.equals("onAudioFocusChange",true) ||
                    f.methodName.contains("audioFocusLoss",true)
            }
        if (explicit) return PauseDecision.ALLOW
        val decision = PauseArbitration.choose(
            hardAllow = false,
            inApp = {
                !appBackground && engine != null && FeatureFaultGuard.test("continuity-pause") {
                    InAppPlaybackContinuity.keepLifecyclePause(engine)
                }
            },
            mini = {
                !appBackground && layer != PauseLayer.WRAPPER && FeatureFaultGuard.test("mini-pause") {
                    InAppMiniPlayer.shouldKeepPlaying(candidate)
                }
            },
            background = {
                // Preserve the established background backend. A wrapper may
                // participate only through its verified underlying engine.
                FeatureFaultGuard.test("background-pause") {
                    when (layer) {
                        PauseLayer.ENGINE, PauseLayer.WRAPPER ->
                            engine != null && SystemMediaBridge.shouldSuppressBackgroundEnginePause(engine)
                        PauseLayer.VIDEO_CONTEXT, PauseLayer.CONTROLLER ->
                            SystemMediaBridge.shouldSuppressLifecyclePause(candidate)
                    }
                }
            }
        )
        val result = when (decision) {
            PauseArbitration.Result.IN_APP -> PauseDecision.IN_APP
            PauseArbitration.Result.MINI -> PauseDecision.MINI
            PauseArbitration.Result.BACKGROUND -> PauseDecision.BACKGROUND
            PauseArbitration.Result.ALLOW -> PauseDecision.ALLOW
        }
        if (result != PauseDecision.ALLOW) {
            val signature = "$layer/$result/" + System.identityHashCode(engine ?: candidate)
            if (signature != lastDecision) {
                lastDecision = signature
                com.yagay.xhongguo.LogUtil.info("统一播放决策: $signature")
            }
        }
        return result
    }
    fun protectPause(candidate: Any?, layer: PauseLayer, verifiedEngine: Any? = null): Boolean =
        decidePause(candidate,layer,verifiedEngine) != PauseDecision.ALLOW

    /** Activity.onPause alone does not prove background. Match the existing
     * backend's process importance test, and discard stale navigation probes. */
    fun onActivityPaused(activity: android.app.Activity?) {
        if (activity == null || !continuityRequested()) return
        val epoch = ++lifecycleEpoch
        main.postDelayed({
            if (epoch != lifecycleEpoch || !continuityRequested()) return@postDelayed
            val info = android.app.ActivityManager.RunningAppProcessInfo()
            val confirmed = runCatching {
                android.app.ActivityManager.getMyMemoryState(info)
                info.importance > android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            }.getOrDefault(false)
            if (confirmed) onBackgroundConfirmed()
        },500L)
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
