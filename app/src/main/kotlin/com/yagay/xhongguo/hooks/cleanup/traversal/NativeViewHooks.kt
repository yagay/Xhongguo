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
    private val navigation:NativeNavigationController,
    private val onInflated:(Any?)->Unit,
    private val onVisibility:(XposedInterface.Chain)->Any?,
    private val onAdded:(View?,View?)->Unit,
    private val hasRecyclerEvidence:()->Boolean,
    private val beforeRecyclerBind:(View?)->Unit,
    private val onRecyclerBound:(View?)->Unit,
    private val onContentChanged:(View?)->Unit,
) {
    fun install(module:MainHook,classLoader:ClassLoader,bindingAudit:HookBindingAudit,registrar:NativeHookRegistrar) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?)=
            registrar.methods(clazz,methodName,hookId,block)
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
        // A recycled slot can change role without a new addView or visibility
        // call. Observe only the canonical text setter and semantic description.
        try {
            val text=android.widget.TextView::class.java.getMethod("setText",CharSequence::class.java,android.widget.TextView.BufferType::class.java)
            registrar.exact(text,"first-draw-text","xh_first_draw_text") { chain->
                val result=chain.proceed()
                if(!ViewMutationRegistry.isMutating())FeatureFaultGuard.run("first-draw-content") { onContentChanged(chain.thisObject as? View) }
                result
            }
            val desc=View::class.java.getMethod("setContentDescription",CharSequence::class.java)
            registrar.exact(desc,"first-draw-description","xh_first_draw_desc") { chain->
                val result=chain.proceed()
                if(!ViewMutationRegistry.isMutating())FeatureFaultGuard.run("first-draw-content") { onContentChanged(chain.thisObject as? View) }
                result
            }
        } catch(e:Exception) { LogUtil.warn("first-draw content observation unavailable "+e.javaClass.simpleName) }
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
                                (hasRecyclerEvidence() || MineUiCleaner.hasOwnedRows())) {
                                val oldItem=runCatching {
                                    chain.thisObject?.let { ClassMemberIndex.publicField(it.javaClass,"itemView")?.get(it) as? View }
                                }.getOrNull()
                                FeatureFaultGuard.run("native-recycler-bind") {
                                    if(hasRecyclerEvidence())beforeRecyclerBind(oldItem)
                                }
                                FeatureFaultGuard.run("native-recycler-bind") {
                                    if(MineUiCleaner.hasOwnedRows())MineUiCleaner.beforeBind(oldItem)
                                }
                            }
                            val result = chain.proceed()
                            val item=runCatching {
                                chain.thisObject?.let { ClassMemberIndex.publicField(it.javaClass,"itemView")?.get(it) as? View }
                            }.getOrNull()
                            FeatureFaultGuard.run("native-recycler-bound") { onRecyclerBound(item) }
                            result
                        })
                }
            }
            LogUtil.info("  ✓ verified recycler bind overloads=" + methods.size)
        } catch (e: Throwable) { LogUtil.warn("  Native recycler bind unavailable: " + e.javaClass.simpleName) }

    }

}
