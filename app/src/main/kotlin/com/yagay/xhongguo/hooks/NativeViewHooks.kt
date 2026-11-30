package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

/** Registers platform and native view events. The existing UI controller
 * owns traversal, claims, dirty work and restoration. */
internal class NativeViewHooks(
    private val names:()->TargetNames.Names,
    private val controlsActive:()->Boolean,
    private val navigation:NativeNavigationController,
    private val onInflated:(Any?)->Unit,
    private val onVisibility:(XposedInterface.Chain)->Any?,
    private val onAdded:(View?,View?)->Unit,
    private val onRecyclerBound:(View?)->Unit,
) {
    fun install(module:MainHook,classLoader:ClassLoader,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
        val profile=names()
        if(profile.shortHolder.isNotBlank() && profile.shortLandscapeMethod.isNotBlank())try {
            val holder=Class.forName(profile.shortHolder,false,classLoader)
            val method=holder.getDeclaredMethod(profile.shortLandscapeMethod,Boolean::class.java)
            NativeHookRegistrar.install(module,method,"fb",Hooker { chain ->
                if(!controlsActive())return@Hooker chain.proceed()
                val args=FeatureFaultGuard.prepare("legacy-landscape-args") {
                    if(chain.getArg(0)==true)chain.args.toTypedArray().apply { this[0]=false } else null
                }
                NativeHookRegistrar.proceed(chain,args)
            })
            LogUtil.info("  ✓ ${profile.shortHolder}.${profile.shortLandscapeMethod}")
        } catch(e:Exception) { LogUtil.warn("  ${profile.shortHolder} 未找到") }

        try {
            val c = Class.forName("android.view.LayoutInflater", false, classLoader)
            ham(c, "inflate", "inf") { chain ->
                val result = chain.proceed()
                onInflated(result)
                result
            }
            LogUtil.info("  ✓ inflate")
        } catch (e: Exception) { LogUtil.error("inflate", e) }

        try {
            val c = Class.forName("android.view.View", false, classLoader)
            ham(c, "setVisibility", "sv") { chain ->
                onVisibility(chain)
            }
            LogUtil.info("  ✓ setVis")
            // Return false (not consumed by the native click handler) for the
            // removed shopping-tab item and any of its icon/text descendants.
            ham(c, "performClick", "shoppingTabPerformClick") { chain ->
                if (navigation.isShoppingMallDisabled() &&
                    navigation.isWithinShoppingTab(chain.thisObject as? View)) {
                    false
                } else {
                    try { navigation.beforeNativeTabClick(chain.thisObject as? View) } catch (e: Throwable) {
                        LogUtil.warn("应用内小窗：点击触发失败 " + e.message)
                    }
                    chain.proceed()
                }
            }
            ham(c, "callOnClick", "shoppingTabCallOnClick") { chain ->
                if (navigation.isShoppingMallDisabled() &&
                    navigation.isWithinShoppingTab(chain.thisObject as? View)) {
                    false
                } else {
                    try { navigation.beforeNativeTabClick(chain.thisObject as? View) } catch (_: Throwable) {}
                    chain.proceed()
                }
            }
        } catch (e: Exception) { LogUtil.error("setVis", e) }
        try {
            val c = Class.forName("android.view.ViewGroup", false, classLoader)
            ham(c, "addView", "av") { chain ->
                val v = try { chain.getArg(0) as? View } catch (_: Throwable) { null }

                val result = chain.proceed()
                onAdded(chain.thisObject as? View,v)
                result
            }
            // Structure can also change synchronously during a scan. Only
            // invalidate a scan-local index, never schedule work for removals.
            ham(c,"removeView","legacy-structure-remove") { chain->
                val result=chain.proceed()
                UiTraversalEngine.current()?.structureChanged(chain.thisObject as? View)
                result
            }
            ham(c,"removeAllViews","legacy-structure-remove-all") { chain->
                val result=chain.proceed()
                UiTraversalEngine.current()?.structureChanged(chain.thisObject as? View)
                result
            }
            LogUtil.info("  ✓ addView")
        } catch (e: Exception) { LogUtil.error("addView", e) }

        try {
            val holder = NativeHookContract.load(classLoader, NativeHookContract.HOLDER)
            val methods = NativeHookContract.methods(holder, NativeHookContract.recyclerBind)
            for ((index, method) in methods.withIndex()) {
                bindingAudit.attempt("native-recycler-bind", method.toGenericString()) {
                    NativeHookRegistrar.install(module,method,"xhRecyclerBind_$index",Hooker { chain ->
                            if (Looper.myLooper() == Looper.getMainLooper() &&
                                MineUiCleaner.hasOwnedRows()) {
                                val mineItem=runCatching {
                                    chain.thisObject?.let { ClassMemberIndex.publicField(it.javaClass,"itemView")?.get(it) as? View }
                                }.getOrNull()
                                MineUiCleaner.beforeBind(mineItem)
                            }
                            val result = chain.proceed()
                            val item=runCatching {
                                chain.thisObject?.let { ClassMemberIndex.publicField(it.javaClass,"itemView")?.get(it) as? View }
                            }.getOrNull()
                            onRecyclerBound(item)
                            result
                        })
                }
            }
            LogUtil.info("  ✓ verified recycler bind overloads=" + methods.size)
        } catch (e: Throwable) { LogUtil.warn("  Native recycler bind unavailable: " + e.javaClass.simpleName) }

    }

}
