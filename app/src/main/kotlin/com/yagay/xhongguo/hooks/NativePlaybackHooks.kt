package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Verified native transport binding. Original host invocation always occurs at most once. */
internal object NativePlaybackHooks {
    @Volatile var installedTransportCount = 0
        private set
    fun install(module: MainHook, loader: ClassLoader, universal: Boolean,
                foreground: () -> Activity?,
                publish: (Any, String, Activity?) -> Unit,
                observe: (Any?, String, Activity?) -> Unit) {
        val engine = NativeHookContract.load(loader, NativeHookContract.ENGINE)
        val transports = NativeHookContract.methods(engine, NativeHookContract.engineTransport)
        val audit = HookBindingAudit()
        var installed = 0
        for ((index, method) in transports.withIndex()) {
            if (audit.attempt("native-transport", method.toGenericString()) {
                module.hook(method).setId("xhSystemMediaTTVideoEngine_$index")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val candidate = chain.thisObject
                        val activity = foreground()
                        val replacingPause = method.name == "pause" &&
                            PlaybackCoordinator.isTransitionPause(candidate)
                        val pauseCall=if(method.name=="pause")PauseCallEvidence() else null
                        val blocked = when (method.name) {
                            "play", "start" -> FeatureFaultGuard.test("series-audio-feed-auto-start") {
                                NativeSeriesMiniBridge.blocksAutomaticFeedStart(candidate,activity)
                            } || FeatureFaultGuard.test("continuity-retired-start") {
                                InAppPlaybackContinuity.blocksRetiredStart(candidate,activity)
                            } || FeatureFaultGuard.test("native-start-gate") {
                                AudioFocusCoordinator.blocksNativeBackgroundStart(candidate, activity)
                            }
                            "pause" -> PlaybackCoordinator.protectPause(candidate,
                                PlaybackCoordinator.PauseLayer.ENGINE,call=pauseCall)
                            "stop" -> PlaybackCoordinator.protectStop(candidate)
                            else -> false
                        }
                        if (blocked) return@Hooker null
                        if (method.name == "pause" && !replacingPause) FeatureFaultGuard.run("native-pause-intent") {
                            InAppPlaybackContinuity.observeUnclassifiedPause(candidate,pauseCall)
                            // User intent is handled before arbitration by PlaybackCoordinator.
                        }
                        val result = chain.proceed()
                        FeatureFaultGuard.run("native-transport-observer") {
                            if (universal) observe(candidate, method.name, activity)
                            else if (candidate != null && method.name !in setOf("start", "release"))
                                publish(candidate, method.name, activity)
                        }
                        result
                    })
            }) installed++
        }
        // The APK has these actual native callbacks; use them to confirm a
        // requested/current engine, never adopt an unrelated preload decoder.
        if (universal) {
            val controller = NativeHookContract.load(loader, NativeHookContract.CONTROLLER)
            for ((index, method) in NativeHookContract.methods(controller,
                    NativeHookContract.controllerState).withIndex()) {
                audit.attempt("native-state-confirmation", method.toGenericString()) {
                    module.hook(method).setId("xhVerifiedNativeState_$index")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            val result = chain.proceed()
                            FeatureFaultGuard.run("native-state-confirmation") {
                                val candidate = chain.getArg(0)
                                if (candidate!=null && NativePlaybackSession.boundEngine(chain.thisObject) === candidate) {
                                    SystemMediaBridge.rememberController(chain.thisObject)
                                    NativePlaybackSession.observeVerifiedCallback(candidate, method.name,
                                        foreground, publish,controllerPlaying=method.name=="onPlaybackStateChanged" && chain.getArg(1)==1)
                                }
                            }
                            result
                        })
                }
            }
        }
        installedTransportCount = installed
        LogUtil.info("  ✓ system media TTVideoEngine transport observers: $installed/" + transports.size)
        audit.report()
    }
}
