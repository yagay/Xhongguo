package com.yagay.xhongguo.hooks

import android.os.Handler
import com.yagay.xhongguo.LogUtil
import io.github.libxposed.api.XposedInterface

/** Registers native player callbacks against the selected process profile.
 * The UI reconciler owns visibility and pause state. */
internal class NativePlayerUiHooks(
    private val mainHandler: Handler,
    private val names: () -> TargetNames.Names,
    private val pkg: () -> String,
    private val settings: () -> RuntimeFeatureSettings,
    private val nativeControls: NativePageControls,
    private val nativeToolbar: LegacyNativeToolbarController,
    private val paused: () -> Boolean,
    private val refreshPauseState: (String, Boolean?) -> Unit,
    private val setPaused: (Boolean, String) -> Unit,
) {
    fun install(classLoader:ClassLoader,registrar:NativeHookRegistrar,scheduleDefaultSpeedApply:(String)->Unit) {
        val profile = names()
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.constructors(clazz,hookId,block)
        val shortVideoHolderClasses =
            listOf(profile.holderBaseS1).filter { it.isNotBlank() }
        var shortPlaybackHookCount = 0
        shortVideoHolderClasses.forEachIndexed { classIndex, className ->
            try {
                val c = Class.forName(className, false, classLoader)
                shortPlaybackHookCount += ham(c, profile.shortStateMethod, "shortState_${classIndex}") { chain ->
                    val holder=chain.thisObject
                    val observed=FeatureFaultGuard.prepare("legacy-holder-state-capture") {
                        val state=chain.args.lastOrNull { it is Int } as? Int
                        state?.let { nativeControls.beginState(holder,it) }
                    }
                    val result = chain.proceed()
                    try {
                        val state=observed?.value
                        if(state==null)nativeControls.register(holder)
                        val committed=nativeControls.finishState(holder,observed)
                        if (holder != null && observed != null && committed && (state == 1 || state == 2)) {
                            mainHandler.post {
                                if (nativeControls.visibleForState(holder, observed)) {
                                    setPaused(state == 2, "$className#${profile.shortStateMethod}=$state")
                                    if (state == 1 && nativeControls.visibleForState(holder, observed))
                                        scheduleDefaultSpeedApply("$className#${profile.shortStateMethod}=1")
                                }
                            }
                        }
                    } catch (e: Throwable) {
                        LogUtil.warn("short-video playback parse failed: $className: $e")
                    }
                    result
                }

            } catch (_: Throwable) {}
        }
        if (profile.shortHolder.isNotBlank()) try {
            val c = Class.forName(profile.shortHolder, false, classLoader)
            hac(c, "shortHolderCtor") { chain ->
                val result = chain.proceed()
                nativeControls.register(chain.thisObject)
                result
            }
            ham(c, "onBind", "shortHolderBind") { chain ->
                val holder=chain.thisObject
                val binding=FeatureFaultGuard.prepare("legacy-holder-bind-capture") {
                    nativeControls.beginState(holder,0)
                }
                val result = chain.proceed()
                nativeControls.finishState(holder,binding)
                if (settings().restorePause) refreshPauseState("short-holder-bind", null)
                result
            }

            try {
                val nativeClean = c.getDeclaredMethod(
                    profile.shortControlsMethod,
                    Boolean::class.java,
                    Boolean::class.java,
                )
                registrar.exact(nativeClean, "shortNativeClean", "shortNativeClean") { chain ->
                        val args=FeatureFaultGuard.prepare("legacy-native-clean-args") {
                            if(nativeControls.shouldClean() && nativeControls.owns(chain.thisObject) && chain.getArg(0)==false) {
                                LogUtil.incr("shortNativeCleanForce")
                                chain.args.toTypedArray().apply { this[0]=true }
                            } else null
                        }
                        NativeHookRegistrar.proceed(chain,args)
                }
            } catch (e: Throwable) {
                LogUtil.warn("  native clean-screen hook missing: $e")
            }

            registrar.exact(c.getDeclaredMethod(profile.shortMaskMethod, Boolean::class.java), "shortMask", "shortMask") { chain ->
                    val result = chain.proceed()
                    if (nativeControls.shouldClean()) chain.thisObject?.let(nativeControls::hideMask)
                    result
            }
        } catch (_: Throwable) {}

        if (pkg() == "com.phoenix.read" && profile.homeFragmentMaskMethod.isNotBlank()) {
            try {
                val homeFragment = Class.forName(
                    "com.dragon.read.component.shortvideo.impl.v2.SeriesBookMallTabFragment",
                    false,
                    classLoader,
                )
                hac(homeFragment, "cnHomeFragmentCtor") { chain ->
                    val result = chain.proceed()
                    nativeControls.registerHome(chain.thisObject)
                    result
                }
                val homeMaskMethod = profile.homeFragmentMaskMethod
                if (homeMaskMethod.isBlank()) throw NoSuchMethodException("homeFragmentMaskMethod blank")
                registrar.exact(homeFragment.getDeclaredMethod(homeMaskMethod, Boolean::class.java), "cnHomeMask", "cnHomeMask") { chain ->
                        nativeControls.registerHome(chain.thisObject)

                        val args=FeatureFaultGuard.prepare("home-mask-native-args") {
                            if(nativeControls.shouldClean() && nativeControls.ownsFragment(chain.thisObject) && chain.getArg(0)==false) {
                                LogUtil.incr("homeNativeCleanForce")
                                chain.args.toTypedArray().apply { this[0]=true }
                            } else null
                        }
                        val result=NativeHookRegistrar.proceed(chain,args)
                        FeatureFaultGuard.run("home-mask-native-after") { chain.thisObject?.let(nativeControls::hideHomeMask) }
                        result
                }
            } catch (e: Throwable) {
                LogUtil.warn("  CN home fragment mask missing: $e")
            }
        }

        LogUtil.info("  ✓ short-video playback detectors: $shortPlaybackHookCount")

        try {
            val c = Class.forName("com.ss.android.videoshop.mediaview.LayerHostMediaLayout", false, classLoader)
            ham(c, "execCommand", "videoCmd") { chain ->
                var command: Int? = null
                try {
                    val cmd = chain.getArg(0)
                    if (cmd != null) command = cmd.javaClass.getMethod("getCommand").invoke(cmd) as? Int
                } catch (_: Throwable) {}
                val result = chain.proceed()
                when (command) {
                    208 -> refreshPauseState("command=208", true)
                    207, 214 -> refreshPauseState("command=$command", false)
                }
                result
            }
            ham(c, "onVideoPause", "videoPauseDirect") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.rememberLayer(chain.thisObject)
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onVideoPause", false)
                if(!TargetNames.isUniversal(profile))setPaused(true,"LayerHostMediaLayout#onVideoPause")
                result
            }
            ham(c, "onVideoPlay", "videoPlayDirect") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.rememberLayer(chain.thisObject)
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onVideoPlay", true)
                SystemMediaBridge.onNativeVideoStart(
                    chain.thisObject, "LayerHostMediaLayout#onVideoPlay")
                if(!TargetNames.isUniversal(profile)) {
                    setPaused(false,"LayerHostMediaLayout#onVideoPlay")
                    scheduleDefaultSpeedApply("LayerHostMediaLayout#onVideoPlay")
                }
                result
            }
            ham(c, "onEnginePlayStart", "xhMediaLayerEngineStart") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.rememberLayer(chain.thisObject)
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onEnginePlayStart", true)
                SystemMediaBridge.onNativeVideoStart(chain.thisObject,
                    "LayerHostMediaLayout#onEnginePlayStart")
                result
            }
            ham(c, "onVideoReleased", "xhMediaLayerReleased") { chain ->
                val result = chain.proceed()
                SystemMediaBridge.onNativeVideoEvent(chain.thisObject,
                    "LayerHostMediaLayout#onVideoReleased", false)
                result
            }
            ham(c, "setCanPlayBackground", "xhNativeVideoBackgroundPermission") { chain ->
                val owner=chain.thisObject
                val value=chain.getArg(0) as? Boolean
                val result=chain.proceed()
                FeatureFaultGuard.run("native-background-flag-observe") {
                    SystemMediaBridge.rememberOriginalBackgroundSetting(owner,value)
                }
                result
            }
        } catch (e: Throwable) { LogUtil.warn("  video command detector missing: $e") }

        fun hookToolbarLayer(className: String, hookId: String) {
            try {
                val c = Class.forName(className, false, classLoader)
                hac(c, hookId) { chain ->
                    val result = chain.proceed()
                    nativeToolbar.register(chain.thisObject)
                    refreshPauseState("layer-created:$className", null)
                    result
                }
            } catch (e: Throwable) { LogUtil.warn("  toolbar layer tracker missing: $className: $e") }
        }
        hookToolbarLayer("com.dragon.read.pages.video.layers.toolbarlayer.ToolbarLayerFixed", "fixedLayer")
        hookToolbarLayer("com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer", "customLayer")

        fun interceptToolbar(chain: XposedInterface.Chain, counter: String, base: Boolean = false): Any? {
            val blocked = FeatureFaultGuard.test("legacy-toolbar-$counter") {
                if (base) nativeToolbar.registerBase(chain.thisObject)
                else nativeToolbar.register(chain.thisObject)
                val config = settings()
                config.master && config.player && !(config.restorePause && paused()) && (base || chain.getArg(0) == true)
            }
            if (!blocked) return chain.proceed()
            LogUtil.incr(counter)
            return null
        }

        if (profile.fixedToolbarShowMethod.isNotBlank()) try {
            val type = Class.forName("com.dragon.read.pages.video.layers.toolbarlayer.ToolbarLayerFixed", false, classLoader)
            ham(type, profile.fixedToolbarShowMethod, "pb") { interceptToolbar(it, "btmBlock") }
        } catch (_: Exception) { LogUtil.warn("ToolbarLayerFixed show hook unavailable") }

        if (profile.customizeToolbarShowMethod.isNotBlank() || profile.customizeToolbarApplyMethod.isNotBlank()) try {
            val type = Class.forName("com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer", false, classLoader)
            if (profile.customizeToolbarShowMethod.isNotBlank()) {
                FeatureFaultGuard.run("legacy-toolbar-top-show-registration") {
                    ham(type, profile.customizeToolbarShowMethod, "pt") { interceptToolbar(it, "topBlock") }
                }
            }
            if (profile.customizeToolbarApplyMethod.isNotBlank()) {
                val method = type.getDeclaredMethod(profile.customizeToolbarApplyMethod,
                    Boolean::class.java, Boolean::class.java, Boolean::class.java)
                registrar.exact(method, "ctS", "ctS") { interceptToolbar(it, "topBlock") }
            }
        } catch (_: Exception) { LogUtil.warn("CustomizeToolbarLayer hook unavailable") }

        if (profile.toolbarBase.isNotBlank()) try {
            val type = Class.forName(profile.toolbarBase, false, classLoader)
            hac(type, "toolbarBaseCtor") { chain ->
                val result = chain.proceed()
                nativeToolbar.registerBase(chain.thisObject)
                result
            }
            val method = type.getDeclaredMethod("a", Boolean::class.java)
            registrar.exact(method, "gt7c", "gt7c") { interceptToolbar(it, "toolbarBlock", base = true) }
        } catch (_: Exception) { LogUtil.warn("Toolbar base hook unavailable") }
    }
}
