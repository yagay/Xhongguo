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
                observe:(Any?,String,Activity?)->Unit,audit:HookBindingAudit) {
        val engine = NativeHookContract.load(loader, NativeHookContract.ENGINE)
        val transports = NativeHookContract.methods(engine, NativeHookContract.engineTransport)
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
    }
    fun installContexts(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar,audit:HookBindingAudit,names:TargetNames.Names,legacyUi:LegacyUiController,scheduleDefaultSpeedApply:(String)->Unit) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?):Int =
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?) =
            registrar.constructors(clazz,hookId,block)
        fun hookPlaybackState(className: String, hookId: String) {
            if (className.isBlank()) return
            try {
                val c = Class.forName(className, false, classLoader)
                val count = ham(c, "onPlaybackStateChanged", hookId) { chain ->
                    val result = chain.proceed()
                    try {
                        val state = if (className == "com.ss.android.videoshop.controller.VideoController") {
                            val engine = chain.getArg(0)
                            val current = NativeMetadataAccess.call(chain.thisObject, "getVideoEngine")
                            if (engine == null || current !== engine) return@ham result
                            val nativeState = chain.getArg(1) as? Int
                            nativeState
                        } else chain.args.lastOrNull { it is Int } as? Int
                        when (state) {
                            1 -> {
                                if (className == "com.ss.android.videoshop.controller.VideoController") {
                                    SystemMediaBridge.rememberController(chain.thisObject)
                                }
                                SystemMediaBridge.onNativePlayback(true, "$className#state=1",
                                    chain.thisObject)
                                legacyUi.setVideoPaused(false, "$className#state=1")
                                scheduleDefaultSpeedApply("$className#state=1")
                            }
                            2 -> {
                                SystemMediaBridge.onNativePlayback(false,
                                    "$className#state=2", chain.thisObject)
                                legacyUi.setVideoPaused(true, "$className#state=2")
                            }
                            0, 3 -> if (legacyUi.gVideoPaused) legacyUi.refreshVideoPauseState("$className#state=$state", false)
                        }
                    } catch (e: Throwable) { LogUtil.warn("playback state parse failed: $className: $e") }
                    result
                }
                LogUtil.info("  playback detector: $className installed=$count")
            } catch (e: Throwable) { LogUtil.warn("  playback detector missing: $className: $e") }
        }

        // The universal controller is installed only by NativePlaybackHooks.
        // Legacy detectors remain confined to a verified legacy profile.
        if(!TargetNames.isUniversal(names)) {
            hookPlaybackState(NativeHookContract.CONTROLLER,"vcState")
            hookPlaybackState(names.playbackState,"nsState")
        }

        // 7.3.5.32 APK confirms these stable VideoShop APIs. The older
        // obfuscated shortHolder (7.3.3.18) no longer exists, so callback
        // observation must not rely on names.shortHolder or legacyUi.gVideoPaused.
        try {
            val videoContextClass = Class.forName(
                "com.ss.android.videoshop.context.VideoContext", false, classLoader
            )
            var mediaHookCount = 0
            for ((methodIndex, method) in NativeHookContract.methods(videoContextClass, NativeHookContract.contextEvents)
                .withIndex()) {
                try {
                    module.hook(method)
                        .setId("xhNativeVideoContext_${method.name}_$methodIndex")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            val result = chain.proceed()
                            try {
                                val action = method.name
                                when (action) {
                                    "onVideoPlay", "onEnginePlayStart", "onFirstPlayStart" -> {
                                        SystemMediaBridge.onNativeVideoEvent(
                                            chain.thisObject, "VideoContext#$action", true)
                                        SystemMediaBridge.onNativeVideoStart(
                                            chain.thisObject, "VideoContext#$action")
                                        if(!TargetNames.isUniversal(names))legacyUi.setVideoPaused(false,"VideoContext#$action")
                                    }
                                    "onVideoPause", "onVideoReleased" -> {
                                        SystemMediaBridge.onNativeVideoEvent(
                                            chain.thisObject, "VideoContext#$action", false)
                                        if(!TargetNames.isUniversal(names))legacyUi.setVideoPaused(true,"VideoContext#$action")
                                    }
                                }
                            } catch (e: Throwable) {
                                LogUtil.warn("系统媒体: VideoContext 事件异常: " + e.message)
                            }
                            result
                        })
                    mediaHookCount++
                } catch (e: Throwable) {
                    LogUtil.warn("系统媒体: VideoContext 回调 Hook 失败 "+
                        method.name + ": " + e.message)
                }
            }
            for (name in listOf("onLifeCycleOnPause", "onLifeCycleOnStop")) {
                videoContextClass.declaredMethods.filter { it.name == name &&
                    HookBindingAudit.instanceVoid(it, "androidx.lifecycle.LifecycleOwner") }
                    .forEachIndexed { index, method ->
                        try {
                            module.hook(method)
                                .setId("xhNativeVideoLifecycle_${name}_$index")
                                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                                .intercept(Hooker { chain ->
                                    LogUtil.info("系统媒体: VideoContext.$name before" +
                                        " isEnabled=" + SystemMediaBridge.enabled)
                                    val result = chain.proceed()
                                    LogUtil.info("系统媒体: VideoContext.$name after")
                                    result
                                })
                        } catch (e: Throwable) {
                            LogUtil.warn("系统媒体: VideoContext lifecycle Hook " +
                                name + " failed: " + e.message)
                        }
                    }
            }
            for ((i, method) in NativeHookContract.methods(videoContextClass, NativeHookContract.contextTransport).withIndex()) {
                module.hook(method)
                    .setId("xhNativeVideoTransport_$i")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (method.name == "pause" && PlaybackCoordinator.protectPause(
                                chain.thisObject, PlaybackCoordinator.PauseLayer.VIDEO_CONTEXT)) {
                            return@Hooker null
                        }
                        val result = chain.proceed()
                        if (method.name == "play") {
                            SystemMediaBridge.onNativeVideoStart(chain.thisObject, "VideoContext#play")
                        } else {
                            SystemMediaBridge.onNativeVideoEvent(
                                chain.thisObject, "VideoContext#pause", false)
                        }
                        result
                    })
                mediaHookCount++
            }
            LogUtil.info("  ✓ system media native VideoContext hooks: $mediaHookCount")
        } catch (e: Throwable) {
            LogUtil.warn("  system media VideoContext hooks missing: " + e)
        }

    }
    fun installControllerGuards(module:MainHook,classLoader:ClassLoader,audit:HookBindingAudit) {
        try {
            val controller = Class.forName(
                "com.ss.android.videoshop.controller.VideoController", false, classLoader
            )
            for ((i, method) in NativeHookContract.methods(controller, listOf(NativeHookContract.sig("play", "void"))).withIndex()) {
                module.hook(method)
                    .setId("xhSystemMediaControllerPlay_$i")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val result = chain.proceed()
                        SystemMediaBridge.onNativeVideoStart(
                            chain.thisObject, "VideoController#play")
                        result
                    })
            }
            LogUtil.info("  ✓ system media native VideoController.play observer")
        } catch (e: Throwable) {
            LogUtil.warn("  system media VideoController.play observer unavailable: " + e.message)
        }

        try {
            val controller = Class.forName("com.ss.android.videoshop.controller.VideoController", false, classLoader)
            val pausingMethods = NativeHookContract.methods(controller,
                listOf(NativeHookContract.sig("pause", "void"), NativeHookContract.sig("pauseVideo", "void")))
            for ((index, method) in pausingMethods.withIndex()) {
                module.hook(method).setId("miniHoldPause_" + index)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (PlaybackCoordinator.protectPause(chain.thisObject,
                                PlaybackCoordinator.PauseLayer.CONTROLLER)) {
                            null
                        } else {
                            val result = chain.proceed()
                            SystemMediaBridge.onNativeVideoEvent(
                                chain.thisObject, "VideoController#pause", false)
                            result
                        }
                    })
            }
            LogUtil.info("  ✓ mini player native pause guards: " + pausingMethods.size)
        } catch (e: Throwable) {
            LogUtil.warn("  mini player pause guard unavailable: " + e.message)
        }

    }

}
