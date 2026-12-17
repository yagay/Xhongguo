package com.yagay.xhongguo.hooks

import android.content.Context
import android.os.Looper
import android.util.Pair
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.MainHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Confine each visibility claim to the dedicated view returned by the native layer. */
internal object NativeAdLayerViews {
    private class Layer(val name: String, val category: Category, val route: String) {
        val views = WeakIdentityStore<View, Unit>()
        val visibility=UiVisibilityOwner(route)
    }

    private val layers = listOf(
        Layer("com.dragon.read.pages.video.layers.adiconlayer.AdIconLayer", Category.ICON, "adIcon"),
        Layer("com.dragon.read.pages.video.layers.advideoendlayer.AdVideoEndLayer", Category.END, "adEnd")
    )

    private val redPacket=Layer("com.dragon.read.component.biz.impl.bookmall.holder.video.VideoRedPacketHolder",Category.RED_PACKET,"adRedPacket")
    private fun allLayers()=layers+redPacket

    private fun concrete(method: Method) = !Modifier.isStatic(method.modifiers) &&
        !Modifier.isAbstract(method.modifiers) && !method.isSynthetic && !method.isBridge

    internal fun selectLayerField(owner: Class<*>, base: Class<*>): Field? = owner.declaredFields.singleOrNull { field ->
        base.isAssignableFrom(field.type) && field.type.name.substringBeforeLast('.') == owner.name.substringBeforeLast('.') &&
            !Modifier.isStatic(field.modifiers) && !field.isSynthetic
    }

    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit, enabled: (Category) -> Boolean) {
        val registrar = NativeHookRegistrar(module, audit)
        for (layer in layers) runCatching {
            val owner = Class.forName(layer.name, false, loader)
            val field = requireNotNull(selectLayerField(owner, FrameLayout::class.java)).apply { isAccessible = true }
            val create = owner.getDeclaredMethod("onCreateView", Context::class.java, LayoutInflater::class.java)
            require(concrete(create) && create.returnType == List::class.java)
            FeatureTrace.route(layer.route, Stage.MATCHED, "dedicated layer view and create-view signature")
            val registered = registrar.exact(create, layer.route, "xh_${layer.route}_create_view") { chain ->
                val result = chain.proceed()
                var omit=false
                if (onMain()) FeatureFaultGuard.run(layer.route) {
                    val view = field.get(chain.thisObject) as? View
                    val entry = (result as? List<*>)?.singleOrNull() as? Pair<*, *>
                    if (view == null || entry?.first !== view) {
                        FeatureTrace.route(layer.route, Stage.BLOCKED, "native list does not contain the dedicated view")
                    } else {
                        layer.views[view] = Unit
                        val blocked=enabled(layer.category)
                        omit=blocked && view.parent==null
                        if(!omit)reconcile(layer, view, blocked)
                    }
                }
                if(omit) {
                    AdRuntimeEvidence.record(layer.route+"BeforeAttach")
                    FeatureTrace.featureBatched(layer.category.key,Stage.APPLIED,"dedicated layer excluded before attach",layer.route)
                    arrayListOf<Any>()
                } else result
            }
            if (!registered) return@runCatching
            // Only hook the layer's own concrete event callback. Always return the original result.
            val event = owner.declaredMethods.singleOrNull { method ->
                method.name == "handleVideoEvent" && method.returnType == java.lang.Boolean.TYPE &&
                    concrete(method) && method.parameterTypes.singleOrNull()?.let { type ->
                        type.isInterface && type.methods.any { it.name == "getType" &&
                            it.parameterCount == 0 && it.returnType == Integer.TYPE }
                    } == true
            }
            if (event != null) registrar.exact(event, layer.route + "ViewRefresh", "xh_${layer.route}_refresh_view") { chain ->
                val result = chain.proceed()
                if (onMain()) FeatureFaultGuard.run(layer.route + "ViewRefresh") {
                    val view = field.get(chain.thisObject) as? View
                    if (view != null && layer.views[view] != null) reconcile(layer, view, enabled(layer.category))
                }
                result
            }
        }.onFailure { error ->
            FeatureTrace.route(layer.route, Stage.MISSING, "dedicated layer signature: " + error.javaClass.simpleName)
        }
    }

    fun installRedPacket(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:(Category)->Boolean) {
        try {
            val holder=Class.forName(redPacket.name,false,loader)
            val field=holder.getField("itemView")
            require(View::class.java.isAssignableFrom(field.type))
            fun observe(receiver:Any?) {
                if(!onMain() || receiver==null)return
                FeatureFaultGuard.run(redPacket.route) {
                    val view=field.get(receiver) as? View ?: return@run
                    redPacket.views[view]=Unit
                    reconcile(redPacket,view,enabled(redPacket.category))
                }
            }
            holder.declaredConstructors.forEachIndexed { index,ctor ->
                audit.observers.observeAfter(module,ctor,"rp","xh_ad_red_packet_ctor_$index") { chain,_->observe(chain.thisObject) }
            }
            // Rebinding the same physical holder must not lose the claim.
            holder.declaredMethods.singleOrNull { concrete(it) && it.returnType==Void.TYPE &&
                it.parameterTypes.map { type->type.name }==listOf(redPacket.name+"\$VideoRedPacketModel","int") }
                ?.let { method ->
                    NativeHookRegistrar(module,audit).exact(method,"rp-bind","xh_ad_red_packet_bind") { chain ->
                        if(enabled(Category.RED_PACKET) && onMain()) {
                            observe(chain.thisObject)
                            AdRuntimeEvidence.record("adRedPacketBeforeBind")
                            null
                        } else chain.proceed()
                    }
                }
        } catch(error:Exception) {
            FeatureTrace.route(redPacket.route,Stage.MISSING,error.javaClass.simpleName)
        } catch(error:LinkageError) {
            FeatureTrace.route(redPacket.route,Stage.MISSING,error.javaClass.simpleName)
        }
    }

    fun applySettings(enabled: (Category) -> Boolean) {
        if (!onMain()) return
        for (layer in allLayers()) {
            val hide = enabled(layer.category)
            for (view in layer.views.keys()) {
                if (hide) FeatureFaultGuard.run(layer.route) { reconcile(layer, view, true) }
                else reconcile(layer, view, false)
            }
        }
    }

    fun recordConstrainedVisibility(view: View, requested: Int, applied: Int) {
        if (requested != View.VISIBLE || applied != View.GONE || view.visibility != View.GONE) return
        val layer = allLayers().firstOrNull { it.visibility.owns(view) } ?: return
        recordHidden(layer)
    }

    private fun recordHidden(layer: Layer) {
        AdRuntimeEvidence.record(if(layer===redPacket)"adRedPacketHidden" else layer.route + "ViewHidden")
        FeatureTrace.featureBatched(layer.category.key, Stage.APPLIED, "dedicated native view hidden", layer.route)
    }

    private fun onMain() = Looper.myLooper() == Looper.getMainLooper()

    private fun reconcile(layer: Layer, view: View, hide: Boolean) {
        if (hide) {
            val before = view.visibility
            layer.visibility.hide(view)
            if (before == View.VISIBLE && view.visibility == View.GONE) recordHidden(layer)
        } else if (layer.visibility.restore(view)) {
            FeatureTrace.feature(layer.category.key, Stage.RESTORED, "dedicated view visibility claim released", layer.route)
        }
    }
}
