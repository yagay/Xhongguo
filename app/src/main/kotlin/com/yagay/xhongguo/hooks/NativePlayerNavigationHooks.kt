package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.view.View
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

internal class NativePlayerNavigationHooks(
    private val mainHandler: Handler,
    private val names: () -> TargetNames.Names,
    private val hostPackage: () -> String,
    private val current: () -> Activity?,
    private val controlsActive: () -> Boolean,
    private val keepNativeNavigation: () -> Boolean,
    private val navigation: NativeNavigationController,
    private val bottom: LegacyBottomNavigationCleaner,
    private val viewport: PlayerViewportController,
    private val registerRightViewAgency: (Any?) -> Unit,
) {
    fun install(module:MainHook,classLoader:ClassLoader,pkg:String,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.constructors(clazz,hookId,block)
        if (pkg == TargetNames.CN_PACKAGE || pkg == TargetNames.OVERSEA_PACKAGE) {
            try {
                val mainClazz = Class.forName("com.dragon.read.pages.main.MainFragmentActivity", false, classLoader)
                val nativeMethods = when {
                    TargetNames.isUniversal(names()) -> listOf("onCreate")
                    pkg == TargetNames.OVERSEA_PACKAGE -> {

                        listOf("onCreate", "B2", "N1", "f1", "j2")
                    }
                    names().profileId == "CN-7.3.3.18" -> {

                        listOf("onCreate", "X0", "z2", "M1", "h2")
                    }
                    names().profileId == "CN-7.3.2.32" -> {

                        listOf("onCreate", "d1", "y2", "L1", "g2")
                    }
                    else -> {

                        listOf("onCreate", "d1", "z2", "L1", "g2")
                    }
                }
                for ((index, methodName) in nativeMethods.withIndex()) {
                    ham(mainClazz, methodName, "nativeBottomFrame_${pkg.hashCode()}_$index") { chain ->
                        val act = chain.thisObject as? Activity
                        val result = chain.proceed()
                        if (act != null && controlsActive()) {
                            mainHandler.post { bottom.enforceNativeMainBottomHidden(act) }
                        }
                        result
                    }
                }
                LogUtil.info("  ✓ native MainFragmentActivity BottomTabFrameLayout | pkg=$pkg")
            } catch (e: Throwable) {
                LogUtil.warn("  native BottomTabFrameLayout Hook 未命中 | pkg=$pkg: $e")
            }

            try {
                val bottomFrameClazz = Class.forName("com.dragon.read.widget.BottomTabFrameLayout", false, classLoader)
                val verifiedBottomMethod = NativeHookContract.methods(bottomFrameClazz,
                    listOf(NativeHookContract.sig("setBottomTabBackground", "void", "int"))).singleOrNull()
                if (verifiedBottomMethod != null && bindingAudit.attempt("native-bottom-background", verifiedBottomMethod.toGenericString()) {
                    NativeHookRegistrar.install(module,verifiedBottomMethod,"nativeBottomBackground_${pkg.hashCode()}",Hooker { chain ->
                            val frame = chain.thisObject as? View
                            val result = chain.proceed()
                            FeatureFaultGuard.run("native-bottom-background") {
                                if (controlsActive() && !keepNativeNavigation()) bottom.collapseNativeMainBottomFrame(frame)
                                if (navigation.isShoppingMallDisabled()) mainHandler.post {
                                    navigation.scanShoppingTabIfNeeded(current(), force = true)
                                }
                            }
                            result
                        })
                }) LogUtil.info("  ✓ verified BottomTabFrameLayout.setBottomTabBackground(int) | pkg=$pkg")
            } catch (e: Throwable) {
                LogUtil.warn("  BottomTabFrameLayout 背景 Hook 未命中 | pkg=$pkg: $e")
            }

            if (!TargetNames.isUniversal(names())) try {
                val maskClassName: String
                val maskMethodName: String
                val maskIdName: String
                when {
                    pkg == TargetNames.OVERSEA_PACKAGE -> {
                        maskClassName = "vq3.a"
                        maskMethodName = "d"
                        maskIdName = "bottom_tab_mask"
                    }
                    names().profileId == "CN-7.3.3.18" -> {
                        maskClassName = "bu3.a"
                        maskMethodName = "e"
                        maskIdName = "ar9"
                    }
                    else -> {

                        maskClassName = "it3.a"
                        maskMethodName = "d"
                        maskIdName = "ar8"
                    }
                }
                val maskController = Class.forName(maskClassName, false, classLoader)
                val bind = maskController.getDeclaredMethod(maskMethodName, View::class.java)
                NativeHookRegistrar.install(module,bind,"videoFeedTabBottomMask_${pkg.hashCode()}",Hooker { chain ->
                        val root = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                        val result = chain.proceed()
                        if (controlsActive()) {
                            try {

                                val controllerMask = ContractResolver.legacyReadField(chain.thisObject, "h") as? View
                                val byId = if (root != null) {
                                    val id = root.resources.getIdentifier(maskIdName, "id", hostPackage())
                                    if (id != 0) root.findViewById<View>(id) else null
                                } else null
                                bottom.collapseNativeVideoFeedBottomMask(controllerMask ?: byId)
                                bottom.enforceNativeMainBottomHidden(current())
                            } catch (_: Throwable) {}
                        }
                        result
                    })
                LogUtil.info("  ✓ VideoFeedTabBottomMask $maskClassName.$maskMethodName | id=$maskIdName")
            } catch (e: Throwable) {
                LogUtil.warn("  VideoFeedTabBottomMask Hook 未命中 | pkg=$pkg: $e")
            }

            try {
                val feedClazz = Class.forName(
                    "com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl",
                    false,
                    classLoader,
                )
                val layoutMethod = when {
                    pkg == TargetNames.OVERSEA_PACKAGE -> "Mf"
                    names().profileId == "CN-7.3.3.18" -> "Lg"

                    else -> "Eg"
                }
                val layoutHooks = if (TargetNames.isUniversal(names())) 0 else
                    ham(feedClazz, layoutMethod, "feedViewportBottomMargin_${pkg.hashCode()}") { chain ->
                    val root = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                    val exactOldFeed = pkg == TargetNames.CN_PACKAGE &&
                        (names().profileId == "CN-7.3.1.32" || names().profileId == "CN-7.3.2.32")
                    val result=viewport.nativeWrite(exactOldFeed) { chain.proceed() }
                    if (controlsActive()) {

                        viewport.schedule(root,if(exactOldFeed)longArrayOf(0L,32L,120L) else longArrayOf(0L))
                    }
                    result
                }
                if(TargetNames.isUniversal(names())) {
                    val create=NativeHookContract.methods(feedClazz,listOf(
                        NativeHookContract.sig("onCreateContent","android.view.View",
                            "android.view.LayoutInflater","android.view.ViewGroup","android.os.Bundle")
                    )).singleOrNull()
                    if(create!=null)registrar.exact(create,"feed-viewport-content","xh_feed_viewport_content") { chain->
                        val result=chain.proceed()
                        val root=result as? View
                        val owner=NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                        if(root!=null && owner!=null && controlsActive())mainHandler.post {
                            if(current()===owner)viewport.schedule(root,longArrayOf(0L,24L,90L))
                        }
                        result
                    }
                }

                val configHooks = ham(feedClazz, "onConfigurationChanged", "feedViewportConfig_${pkg.hashCode()}") { chain ->
                    val result = chain.proceed()
                    if (controlsActive()) {
                        val root = if(TargetNames.isUniversal(names()))
                            NativeMetadataAccess.call(chain.thisObject,"getContentView") as? View
                        else current()?.window?.decorView
                        viewport.schedule(root,longArrayOf(0L,24L,90L,180L))
                    }
                    result
                }
                LogUtil.info("  Feed viewport hooks layout=$layoutHooks config=$configHooks | pkg=$pkg")
            } catch (e: Throwable) {
                LogUtil.warn("  VideoFeedTabFragmentImpl bottomMargin Hook 未命中 | pkg=$pkg: $e")
            }

            if (pkg == TargetNames.CN_PACKAGE &&
                (names().profileId == "CN-7.3.1.32" || names().profileId == "CN-7.3.2.32")) {
                try {
                    val uiUtils = Class.forName("com.bytedance.common.utility.UIUtils", false, classLoader)
                    val updateMargin = uiUtils.getDeclaredMethod(
                        "updateLayoutMargin",
                        View::class.java,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                        Int::class.javaPrimitiveType,
                    )
                    NativeHookRegistrar.install(module,updateMargin,"oldFeedBottomMarginWrite_${pkg.hashCode()}",Hooker { chain ->
                            var replacementArgs: Array<Any?>? = null
                            if(viewport.intercepting()) {
                                val view = try { chain.getArg(0) as? View } catch (_: Throwable) { null }
                                val bottom = try { chain.getArg(4) as? Int } catch (_: Throwable) { null }
                                if (view != null && bottom != null && bottom > 0) {
                                    replacementArgs = chain.args.toTypedArray().also { it[4] = 0 }
                                    viewport.rememberNativeWrite(view,bottom)
                                    LogUtil.info("旧版首页 bottomMargin 写入已拦截 | profile=${names().profileId} | id=${ResourceNameIndex.entry(view)} | ${bottom}px -> 0")
                                    LogUtil.incr("oldFeedBottomMarginWriteBlock")
                                }
                            }
                            if (replacementArgs != null) chain.proceed(replacementArgs) else chain.proceed()
                        })
                    LogUtil.info("  ✓ old CN UIUtils.updateLayoutMargin 精确拦截 | profile=${names().profileId}")
                } catch (e: Throwable) {
                    LogUtil.warn("  old CN updateLayoutMargin 精确拦截未命中: $e")
                }
            }
        }

        if (names().rightViewAgency.isNotBlank() && names().rightViewAgencyEventMethod.isNotBlank()) try {
            val agencyClass = Class.forName(names().rightViewAgency, false, classLoader)
            hac(agencyClass, "rightViewAgencyCtor") { chain ->
                val result = chain.proceed()
                registerRightViewAgency(chain.thisObject)
                result
            }

            ham(agencyClass, names().rightViewAgencyEventMethod, "rightViewAgencyEvent") { chain ->
                registerRightViewAgency(chain.thisObject)
                chain.proceed()
            }
            LogUtil.info("  ✓ 评论区 Agency ${names().rightViewAgency}.${names().rightViewAgencyEventMethod}")
        } catch (e: Throwable) {
            LogUtil.warn("  评论区 Agency Hook 失败: $e")
        }

    }
}
