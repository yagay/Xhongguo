package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.util.Pair
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Modifier

/** Legacy toolbar recognition and visibility are co-located; layout listeners
 * always revalidate the current page and settings. */
internal class SeriesToolbarController(private val current:()->Activity?,private val configured:()->Boolean,
    private val enabled:()->Boolean,private val inDecor:(View?)->Boolean,
    private val texts:(View?,Int)->List<String>,private val visibility:LegacyVisibilityOwners) {
    private val gSeriesGuardedViews = WeakIdentityStore<View, Boolean>()

    private val gKnownSeriesToolbars = WeakIdentityStore<View, Int>()
    private val nativeViews=WeakIdentityStore<View,Int>()

    fun installNative(loader:ClassLoader,registrar:NativeHookRegistrar) {
        val fixed="com.dragon.read.pages.video.layers.toolbarlayer.ToolbarLayerFixed"
        val custom="com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer"
        val top="com.dragon.read.pages.video.customizelayouts.CustomizeTopToolbarLayout"
        val bottom="com.dragon.read.pages.video.customizelayouts.CustomizeBottomBarLayout"
        for(layerName in listOf(fixed,custom))runCatching {
            val owner=Class.forName(layerName,false,loader)
            val create=NativeMethodRole.concrete(owner,"onCreateView",List::class.java,
                Context::class.java,LayoutInflater::class.java)
            val root=owner.declaredFields.filter {
                !Modifier.isStatic(it.modifiers) && !it.isSynthetic && ViewGroup::class.java.isAssignableFrom(it.type)
            }.single().apply { isAccessible=true }
            val children=if(layerName==custom)listOf(top to 1,bottom to 2).map { (type,kind)->
                requireNotNull(ContractResolver.typedField(root.type,Class.forName(type,false,loader))) to kind
            } else emptyList()
            registrar.exact(create,"native-toolbar-view","xh_toolbar_view_"+owner.simpleName) { chain->
                val result=chain.proceed()
                if(Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run("native-toolbar-view") {
                    val view=root.get(chain.thisObject) as? ViewGroup
                    val entry=(result as? List<*>)?.singleOrNull() as? Pair<*,*>
                    if(view==null || entry?.first!==view)return@run
                    if(children.isEmpty())registerNativeView(view,2)
                    else for((field,kind) in children) {
                        val child=field.get(view) as? View ?: continue
                        var parent=child.parent
                        while(parent is View && parent!==view)parent=parent.parent
                        if(parent===view)registerNativeView(child,kind)
                    }
                }
                result
            }
        }.onFailure { LogUtil.warn("原生工具栏视图合同未绑定 "+layerName+" "+it.javaClass.simpleName) }
    }

    private fun registerNativeView(view:View,kind:Int) {
        if(nativeViews.put(view,kind)==null) {
            view.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v:View) {
                    if(inDecor(v)) { remember(v,kind);hideMatched(v,kind) }
                }
                override fun onViewDetachedFromWindow(v:View) {
                    synchronized(gKnownSeriesToolbars) { gKnownSeriesToolbars.remove(v) }
                    FeatureFaultGuard.run("native-toolbar-detach") { visibility.restore(v,LegacyVisibilityRole.TOOLBAR) }
                }
            })
        }
        if(view.isAttachedToWindow && inDecor(view)) { remember(view,kind);hideMatched(view,kind) }
    }

    // Native views register their own attachment lifecycle in installNative.
    fun installGuard(v:View?) { if(v!=null && kind(v)!=0)remember(v,kind(v)) }
    fun guardMask():Int=0
    fun kind(v:View?):Int {
        if(v !is ViewGroup || !inDecor(v))return 0
        if(NativeBusinessResolver.knownPage(current()?.javaClass)!=NativeBusinessResolver.Page.SERIES)return 0
        nativeViews[v]?.let { return it }
        return if(NativeMetadataAccess.extendsType(v.javaClass,"com.dragon.read.component.seriessdk.ui.titlebar.CommonTitleBar"))1 else 0
    }

    fun remember(v: View?, kind: Int) {
        if (v == null || kind == 0) return
        synchronized(gKnownSeriesToolbars) { gKnownSeriesToolbars[v] = kind }
    }

    fun snapshot(): List<Pair<View, Int>> = synchronized(gKnownSeriesToolbars) {
        gKnownSeriesToolbars.snapshot().mapNotNull { (view, kind) ->
            if (view.isAttachedToWindow && inDecor(view)) Pair(view, kind) else null
        }
    }

    fun hideMatched(v:View,kind:Int):Boolean {
        if(!enabled() || kind==0 || !inDecor(v))return false
        remember(v, kind)
        try {
            if(v.visibility==View.VISIBLE || ViewMutationRegistry.desired(v)==View.VISIBLE) {

                visibility.hide(v,LegacyVisibilityRole.TOOLBAR,View.INVISIBLE)
                LogUtil.incr(if (kind == 1) "seriesTopHide" else "seriesBottomHide")
            }
        } catch (_: Throwable) {}
        return true
    }
}
