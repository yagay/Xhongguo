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

    fun installGuard(v: View?) {
        if (v !is ViewGroup) return
        if (v.javaClass.name != "androidx.constraintlayout.widget.ConstraintLayout") return
        try { if (v.id > 0) return } catch (_: Throwable) {}
        synchronized(gSeriesGuardedViews) {
            if (gSeriesGuardedViews.containsKey(v)) return
            gSeriesGuardedViews[v] = true
        }
        try {
            v.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                if (!enabled()) return@addOnLayoutChangeListener
                val kind = kind(view)
                if (kind != 0) remember(view, kind)
                if (kind != 0 && view.visibility == View.VISIBLE) {

                    visibility.hide(view,LegacyVisibilityRole.TOOLBAR,View.INVISIBLE)
                    LogUtil.incr("seriesLayoutGuardHide")
                }
            }
        } catch (_: Throwable) {}
    }

    fun guardMask():Int =
        if(configured())LegacyUiRules.TOOLBAR_GUARD else 0

    fun kind(v: View?): Int {
        if (v !is ViewGroup) return 0
        if (!inDecor(v)) return 0
        nativeViews[v]?.let { return it }
        if(
            NativeBusinessResolver.knownPage(current()?.javaClass)==NativeBusinessResolver.Page.SERIES &&
            NativeMetadataAccess.extendsType(v.javaClass,"com.dragon.read.component.seriessdk.ui.titlebar.CommonTitleBar"))
            return 1
        if (v.javaClass.name != "androidx.constraintlayout.widget.ConstraintLayout") return 0
        try { if (v.id > 0) return 0 } catch (_: Throwable) {}
        if (v.paddingLeft != 0 || v.paddingTop != 0 || v.paddingRight != 0 || v.paddingBottom != 0) return 0
        try {
            val lp = v.layoutParams
            if (lp is ViewGroup.MarginLayoutParams &&
                (lp.leftMargin != 0 || lp.topMargin != 0 || lp.rightMargin != 0 || lp.bottomMargin != 0)) return 0
        } catch (_: Throwable) {}

        val density = try { v.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
        val width = if (v.width > 0) v.width else v.measuredWidth
        val height = if (v.height > 0) v.height else v.measuredHeight
        if (width <= 0 || height <= 0) return 0
        val heightDp = height / density
        val parentWidth = ((v.parent as? View)?.width ?: 0).takeIf { it > 0 }
            ?: try { v.resources.displayMetrics.widthPixels } catch (_: Throwable) { width }
        val widthRatio = if (parentWidth > 0) width.toFloat() / parentWidth.toFloat() else 1f

        run {
                val act = current()
                if (act?.javaClass?.name !=
                    "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity")
                    return 0
                val loc = IntArray(2)
                try { v.getLocationOnScreen(loc) } catch (_: Throwable) { return 0 }
                val screenHeight = act.resources.displayMetrics.heightPixels
                val validShape = heightDp in 33f..58f &&
                    widthRatio >= 0.82f && v.childCount in 2..16
                if (!validShape) return 0
                val labels = texts(v, 4).map { it.replace(" ", "") }
                val contentEvidence = labels.any { t ->
                    t.contains("全集") || t.contains("选集") ||
                        t.contains("第") && t.contains("集") ||
                        t.contains("播放") || t.contains("返回")
                } || (0 until v.childCount).any { idx ->
                    v.getChildAt(idx) is android.widget.SeekBar
                }
                // Do not hide a fullscreen dialog or a random panel just
                // because it happens to have the same size as a toolbar.
                if (!contentEvidence) return 0
                if (loc[1] >= 0 && loc[1] < screenHeight * 0.17f) return 1
                if (loc[1] > screenHeight * 0.62f &&
                    loc[1] < screenHeight * 0.97f) return 2
        }
        return 0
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
