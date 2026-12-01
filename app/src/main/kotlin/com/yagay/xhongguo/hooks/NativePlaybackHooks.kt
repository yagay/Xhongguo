package com.yagay.xhongguo.hooks

import android.app.Activity
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook

/** Verified native transport binding. Original host invocation always occurs at most once. */
internal object NativePlaybackHooks {
    @Volatile var installedTransportCount = 0
        private set
    fun install(module: MainHook, loader: ClassLoader,
                foreground: () -> Activity?,
                publish: (Any, String, Activity?) -> Unit,
                observe:(Any?,String,Activity?,NativePlaybackSession.TerminalObservation?)->Unit,audit:HookBindingAudit) {
        val engine = NativeHookContract.load(loader, NativeHookContract.ENGINE)
        val transports = NativeHookContract.methods(engine, NativeHookContract.engineTransport)
        val registrar=NativeHookRegistrar(module,audit)
        var installed = 0
        for ((index, method) in transports.withIndex()) {
            if (registrar.exact(method,"native-transport","xhSystemMediaTTVideoEngine_$index") { chain ->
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
                        if (blocked) return@exact null
                        if (method.name == "pause" && !replacingPause) FeatureFaultGuard.run("native-pause-intent") {
                            InAppPlaybackContinuity.observeUnclassifiedPause(candidate,pauseCall)
                            // User intent is handled before arbitration by PlaybackCoordinator.
                        }
                        val terminal=NativePlaybackSession.captureTerminal(candidate,method.name)
                        val result = chain.proceed()
                        FeatureFaultGuard.run("native-transport-observer") {
                            observe(candidate,method.name,activity,terminal)
                        }
                        result
            }) installed++
        }
        // The APK has these actual native callbacks; use them to confirm a
        // requested/current engine, never adopt an unrelated preload decoder.
        run {
            val controller = NativeHookContract.load(loader, NativeHookContract.CONTROLLER)
            for (method in NativeHookContract.methods(controller,NativeHookContract.controllerState)) {
                audit.observers.observe(module,method,"native-state-confirmation") { chain ->
                    val candidate=chain.getArg(0)
                    val receiver=chain.thisObject
                    if(candidate==null || receiver==null || NativePlaybackSession.boundEngine(receiver)!==candidate)
                        return@observe null
                    val stamp=NativePlaybackSession.captureCallback(candidate)
                    val playing=method.name=="onPlaybackStateChanged" && chain.getArg(1)==1
                    val ticket=SystemMediaBridge.captureVideoShopOwner(receiver)
                    ({
                        if(NativePlaybackSession.boundEngine(receiver)===candidate && NativePlaybackSession.callbackCurrent(candidate,stamp)) {
                            NativePlaybackSession.observeVerifiedCallback(candidate,method.name,foreground,publish,controllerPlaying=playing)
                            if(ticket!=null)SystemMediaBridge.publishVideoShopOwner(ticket)
                            else SystemMediaBridge.observeVideoShopOwner(receiver)
                        }
                    })
                }
            }
        }
        installedTransportCount = installed
        LogUtil.info("  ✓ system media TTVideoEngine transport observers: $installed/" + transports.size)
    }
    fun installContexts(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val registrar=NativeHookRegistrar(module,audit)
        // Both SDK layers declare the same exact public listener contract.
        // Capture before native dispatch, and publish only after success.
        for((owner,route) in listOf(NativeHookContract.CONTEXT to "context",NativeHookContract.LAYER to "layer")) {
            val type=NativeHookContract.load(loader,owner) ?: continue
            for(method in NativeHookContract.methods(type,NativeHookContract.contextEvents)) {
                val id="videoshop-owner-$route-${method.name}"
                audit.observers.observe(module,method,id) { chain ->
                    SystemMediaBridge.captureVideoShopOwner(chain.thisObject)?.let { ticket ->
                        { SystemMediaBridge.publishVideoShopOwner(ticket) }
                    }
                }
            }
        }
        val context=NativeHookContract.load(loader,NativeHookContract.CONTEXT) ?: return
        for(method in NativeHookContract.methods(context,NativeHookContract.contextTransport)) {
            val id="videoshop-context-${method.name}"
            registrar.exact(method,id,id) { chain ->
                if(method.name=="pause" && PlaybackCoordinator.protectPause(chain.thisObject,
                        PlaybackCoordinator.PauseLayer.VIDEO_CONTEXT))return@exact null
                val ticket=FeatureFaultGuard.prepare("videoshop-owner-transport") {
                    SystemMediaBridge.captureVideoShopOwner(chain.thisObject)
                }
                val result=chain.proceed()
                FeatureFaultGuard.run("videoshop-owner-transport") { SystemMediaBridge.publishVideoShopOwner(ticket) }
                result
            }
        }
        // Removed before/after logging-only lifecycle hooks: the Activity
        // lifecycle router and engine transport are the actual execution owners.
    }
    fun installControllerGuards(module:MainHook,classLoader:ClassLoader,audit:HookBindingAudit) {
        val controller=NativeHookContract.load(classLoader,NativeHookContract.CONTROLLER) ?: return
        val registrar=NativeHookRegistrar(module,audit)
        for(method in NativeHookContract.methods(controller,listOf(NativeHookContract.sig("play","void"),
            NativeHookContract.sig("pause","void"),NativeHookContract.sig("pauseVideo","void")))) {
            val id="videoshop-controller-${method.name}"
            registrar.exact(method,id,id) { chain ->
                if(method.name!="play" && PlaybackCoordinator.protectPause(chain.thisObject,
                        PlaybackCoordinator.PauseLayer.CONTROLLER))return@exact null
                val ticket=FeatureFaultGuard.prepare("videoshop-owner-transport") {
                    SystemMediaBridge.captureVideoShopOwner(chain.thisObject)
                }
                val result=chain.proceed()
                FeatureFaultGuard.run("videoshop-owner-transport") { SystemMediaBridge.publishVideoShopOwner(ticket) }
                result
            }
        }
    }
}
