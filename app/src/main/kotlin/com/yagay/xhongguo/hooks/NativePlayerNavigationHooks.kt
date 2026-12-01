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
    private val current: () -> Activity?,
    private val controlsActive: () -> Boolean,
    private val keepNativeNavigation: () -> Boolean,
    private val navigation: NativeNavigationController,
    private val bottom: LegacyBottomNavigationCleaner,
    private val viewport: PlayerViewportController,
) {
    fun install(module:MainHook,classLoader:ClassLoader,pkg:String,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
        if (pkg == TargetNames.CN_PACKAGE) {
            try {
                val mainClazz = Class.forName("com.dragon.read.pages.main.MainFragmentActivity", false, classLoader)
                val nativeMethods = listOf("onCreate")
                for ((index, methodName) in nativeMethods.withIndex()) {
                    ham(mainClazz, methodName, "nativeBottomFrame_${pkg.hashCode()}_$index") { chain ->
                        val act = chain.thisObject as? Activity
                        val result = chain.proceed()
                        if (act != null && controlsActive()) {
                            mainHandler.post { if(current()===act && controlsActive())bottom.enforceNativeMainBottomHidden(act) }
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
                if (verifiedBottomMethod != null) {
                    val installed=registrar.exact(verifiedBottomMethod,"native-bottom-background","nativeBottomBackground_${pkg.hashCode()}") { chain ->
                        val owner=current()
                        val frame=chain.thisObject as? View
                        val result=chain.proceed()
                        FeatureFaultGuard.run("native-bottom-background") {
                            if(owner!=null && current()===owner && frame!=null && NativeWindowRoots.acceptsHotView(owner,frame)) {
                                if(controlsActive() && !keepNativeNavigation())bottom.collapseNativeMainBottomFrame(frame)
                                if(navigation.isShoppingMallDisabled())mainHandler.post {
                                    if(current()===owner)navigation.scanShoppingTabIfNeeded(owner,force=true)
                                }
                            }
                        }
                        result
                    }
                    if(installed)LogUtil.info("  ✓ verified BottomTabFrameLayout.setBottomTabBackground(int) | pkg=$pkg")
                }
            } catch (e: Throwable) {
                LogUtil.warn("  BottomTabFrameLayout 背景 Hook 未命中 | pkg=$pkg: $e")
            }

            try {
                val feedClazz = Class.forName(
                    "com.dragon.read.component.shortvideo.impl.feedtab.VideoFeedTabFragmentImpl",
                    false,
                    classLoader,
                )
                run {
                    val create=NativeHookContract.methods(feedClazz,listOf(
                        NativeHookContract.sig("onCreateContent","android.view.View",
                            "android.view.LayoutInflater","android.view.ViewGroup","android.os.Bundle")
                    )).singleOrNull()
                    if(create!=null)registrar.exact(create,"feed-viewport-content","xh_feed_viewport_content") { chain->
                        val owner=NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                        val result=chain.proceed()
                        val root=result as? View
                        if(root!=null && owner!=null && controlsActive())mainHandler.post {
                            if(current()===owner)viewport.schedule(root,longArrayOf(0L,24L,90L))
                        }
                        result
                    }
                }

                val configHooks = ham(feedClazz, "onConfigurationChanged", "feedViewportConfig_${pkg.hashCode()}") { chain ->
                    val owner=NativeMetadataAccess.call(chain.thisObject,"getActivity") as? Activity
                    val result = chain.proceed()
                    if (owner!=null && current()===owner && controlsActive()) {
                        val root = NativeMetadataAccess.call(chain.thisObject,"getContentView") as? View
                        viewport.schedule(root,longArrayOf(0L,24L,90L,180L))
                    }
                    result
                }
                LogUtil.info("  Feed viewport hooks config=$configHooks | pkg=$pkg")
            } catch (e: Throwable) {
                LogUtil.warn("  VideoFeedTabFragmentImpl bottomMargin Hook 未命中 | pkg=$pkg: $e")
            }

        }
    }
}
