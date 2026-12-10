package com.yagay.xhongguo.hooks

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Dedicated home header controls, never infer from tab labels, screen positions
 * or the number of remaining tabs. Physical roles audited in the official APK:
 * a native scale image with a side-drawer click, compact search tint delegate,
 * and a typed expanded search view. Only fields proven inside this fragment root. */
internal object NativeHomeHeaderCleaner {
    const val MENU_KEY="player_control_home_menu"
    const val SEARCH_KEY="player_control_home_search"
    val keys=setOf(MENU_KEY,SEARCH_KEY)
    private const val OWNER="com.dragon.read.component.biz.impl.seriesmall.SeriesMallFragment"
    private const val SCALE="com.dragon.read.base.basescale.ScaleImageView"
    private const val SEARCH="com.dragon.read.component.biz.impl.bookmall.search.SearchWordDisplayView"
    private const val GRADIENT="com.dragon.read.base.skin.SkinGradientChangeMgr"
    private const val ROUTE="native-home-header"
    private const val TABS="com.dragon.read.widget.tab.SlidingTabLayout"
    private data class TabAlignment(val strip:WeakReference<android.widget.LinearLayout>,val gravity:Int,val fillViewport:Boolean)
    private val tabAlignment=WeakIdentityStore<android.widget.HorizontalScrollView,TabAlignment>()
    private val tabOwners=WeakIdentityStore<View,WeakReference<View>>()
    private fun restoreTabs(root:View) {
        for((scroll,record) in tabAlignment.snapshot()) {
            if(tabOwners[scroll]?.get()!==root)continue
            record.strip.get()?.let { strip->
                if((strip.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)==android.view.Gravity.CENTER_HORIZONTAL)
                    strip.gravity=(strip.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK.inv()) or
                        (record.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK)
            }
            if(scroll.isFillViewport)scroll.isFillViewport=record.fillViewport
            tabAlignment.remove(scroll);tabOwners.remove(scroll)
        }
    }
    private fun alignTabs(root:View) {
        val scroll=UiTraversalEngine.collect(root,1200).filterIsInstance<android.widget.HorizontalScrollView>()
            .filter { NativeMetadataAccess.extendsType(it.javaClass,TABS) }.singleOrNull() ?: return
        if(scroll.childCount!=1)return
        val strip=scroll.getChildAt(0) as? android.widget.LinearLayout ?:return
        if(strip.orientation!=android.widget.LinearLayout.HORIZONTAL)return
        // Preserve native child widths, weights, margins and indicator geometry.
        // A full viewport lets the compact strip center its children; overflow still scrolls.
        val existing=tabAlignment[scroll]
        if(existing!=null && existing.strip.get()!==strip)restoreTabs(root)
        if(tabAlignment[scroll]==null) {
            tabAlignment[scroll]=TabAlignment(WeakReference(strip),strip.gravity,scroll.isFillViewport)
            tabOwners[scroll]=WeakReference(root)
            LogUtil.info("首页顶部分类: native compact center applied "+scroll.javaClass.name)
        }
        val gravity=(strip.gravity and android.view.Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK.inv()) or android.view.Gravity.CENTER_HORIZONTAL
        if(strip.gravity!=gravity)strip.gravity=gravity
        if(!scroll.isFillViewport)scroll.isFillViewport=true
    }
    private fun token(key:String)=ROUTE+":"+key
    private data class Shape(val menu:Field?,val expanded:Field?,val compact:Pair<Field,Field>?,val directViews:List<Field>)
    private data class Binding(val root:WeakReference<View>,val shape:Shape)
    private val bindings=WeakIdentityStore<Any,Binding>()
    private var menuEnabled=false
    private var searchEnabled=false
    private var restoreOnPause=false
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    private fun instanceFields(c:Class<*>)=c.declaredFields.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
    private fun accessible(f:Field)=f.apply { isAccessible=true }
    private fun shape(owner:Class<*>):Shape {
        val fields=instanceFields(owner)
        val menu=fields.singleOrNull { it.type.name==SCALE }?.let(::accessible)
        val expanded=fields.singleOrNull { it.type.name==SEARCH }?.let(::accessible)
        // The compact search target has a dedicated delegate taking View,
        // storing only View, ColorStateList, and a boolean theme-state flag.
        // Verify its skin-gradient callback, not the obfuscated field name.
        val compact=fields.mapNotNull { outer->
            val c=outer.type
            if(c.isPrimitive || c.isArray || c.isInterface ||
                c.name.startsWith("java.") || c.name.startsWith("android.") ||
                View::class.java.isAssignableFrom(c))return@mapNotNull null
            runCatching {
                val inner=instanceFields(c)
                if(inner.size!=3 || inner.none { it.type==ColorStateList::class.java } ||
                    inner.none { it.type==Boolean::class.javaPrimitiveType })return@runCatching null
                val view=inner.singleOrNull { it.type==View::class.java } ?: return@runCatching null
                if(c.declaredConstructors.none { it.parameterTypes.toList()==listOf(View::class.java) })return@runCatching null
                if(c.declaredMethods.none { m->!Modifier.isStatic(m.modifiers) &&
                        m.returnType==Boolean::class.javaPrimitiveType &&
                        m.parameterCount==2 && m.parameterTypes[0].name.startsWith(GRADIENT+"\$") &&
                        m.parameterTypes[1]==Boolean::class.javaPrimitiveType })return@runCatching null
                accessible(outer) to accessible(view)
            }.getOrNull()
        }.singleOrNull()
        return Shape(menu,expanded,compact,fields.filter { it.type==View::class.java }.map(::accessible))
    }
    private fun inRoot(root:View,v:View?)=v?.takeIf { it!==root && UiTraversalEngine.contains(root,it) }
    private fun targetViews(owner:Any,binding:Binding):Map<String,List<View>> {
        val root=binding.root.get() ?: return emptyMap()
        val s=binding.shape
        val menu=inRoot(root,s.menu?.get(owner) as? View)?.takeIf { it.hasOnClickListeners() }
        val expanded=inRoot(root,s.expanded?.get(owner) as? View)
        val compact=s.compact?.let { (outer,inner)->
            val delegate=outer.get(owner) ?: return@let null
            val view=inRoot(root,inner.get(delegate) as? View) ?: return@let null
            // Same live object must also be stored directly by SeriesMallFragment.
            val confirmed=s.directViews.any {
                runCatching { it.get(owner)===view }.getOrDefault(false)
            }
            view.takeIf { confirmed }
        }
        return mapOf(MENU_KEY to listOfNotNull(menu),SEARCH_KEY to listOfNotNull(compact,expanded).distinct())
    }
    private fun release(key:String,view:View) {
        if(ViewMutationRegistry.release(view,token(key)) { view.visibility=it })
            FeatureTrace.featureBatched(key,Stage.RESTORED,"header visibility restored",ROUTE)
    }
    fun configure(menu:Boolean,search:Boolean) {
        menuEnabled=menu;searchEnabled=search
        refresh()
    }
    fun restoreOnPause(value:Boolean) { restoreOnPause=value;refresh() }
    private fun enabled(key:String)=!ControlRevealController.revealed() &&
        (if(key==MENU_KEY)menuEnabled else searchEnabled)
    fun refresh() {
        if(!main())return
        for(key in keys)if(!enabled(key))ViewMutationRegistry.snapshot(token(key)).forEach { release(key,it) }
        for((owner,binding) in bindings.snapshot()) {
            if(binding.root.get()==null)bindings.remove(owner)
            else FeatureFaultGuard.run(ROUTE) { apply(owner,binding) }
        }
    }
    private fun apply(owner:Any,binding:Binding) {
        if(!main())return
        val root=binding.root.get() ?: return
        if(!menuEnabled && !searchEnabled) { restoreTabs(root);return }
        if(MessagePageBoundary.protected(MessagePageBoundary.activity(root.context))) {
            restoreTabs(root)
            for(key in keys)ViewMutationRegistry.snapshot(token(key)).filter { UiTraversalEngine.contains(root,it) }.forEach { release(key,it) }
            return
        }
        val paused=restoreOnPause && NativePlaybackSession.pausedFor(MessagePageBoundary.activity(root.context))==true
        if(paused || ControlRevealController.revealed()) {
            restoreTabs(root)
            for(key in keys)ViewMutationRegistry.snapshot(token(key)).filter { UiTraversalEngine.contains(root,it) }.forEach { release(key,it) }
            return
        }
        val targets=targetViews(owner,binding)
        for(key in keys) {
            val views=targets[key].orEmpty()
            ViewMutationRegistry.snapshot(token(key)).filter { UiTraversalEngine.contains(root,it) && (!enabled(key) || it !in views) }
                .forEach { release(key,it) }
            if(!enabled(key))continue
            if(views.isEmpty()) {
                FeatureTrace.featureBatched(key,Stage.MISSING,"native header role unresolved",ROUTE)
                continue
            }
            for(view in views) {
                val visible=view.visibility==View.VISIBLE
                if(visible || ViewMutationRegistry.owns(view,token(key))) {
                    ViewMutationRegistry.hide(view,token(key)) { view.visibility=it }
                    if(visible && view.visibility==View.GONE)
                        FeatureTrace.featureBatched(key,Stage.APPLIED,"native header control GONE: "+view.javaClass.name,ROUTE)
                } else {
                    // Register even when the host has not shown it yet; the
                    // shared visibility hook constrains a later VISIBLE request.
                    ViewMutationRegistry.claim(view,token(key),View.GONE)
                }
            }
        }
        if(keys.any { enabled(it) && targets[it].orEmpty().any { v->ViewMutationRegistry.owns(v,token(it)) } })alignTabs(root)
        else restoreTabs(root)
    }
    private fun retire(owner:Any) {
        val root=bindings.remove(owner)?.root?.get() ?: return
        restoreTabs(root)
        for(key in keys)ViewMutationRegistry.snapshot(token(key))
            .filter { UiTraversalEngine.contains(root,it) }.forEach { release(key,it) }
    }
    fun recordVisibility(view:View,requested:Int,actual:Int) {
        if(requested!=View.VISIBLE || actual!=View.GONE || view.visibility!=View.GONE)return
        for(key in keys)if(ViewMutationRegistry.owns(view,token(key)))
            FeatureTrace.featureBatched(key,Stage.APPLIED,"native header rebind constrained",ROUTE)
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        runCatching {
            val owner=Class.forName(OWNER,false,loader)
            val resolved=shape(owner)
            if(resolved.menu==null)FeatureTrace.feature(MENU_KEY,Stage.MISSING,"side drawer field role",ROUTE)
            if(resolved.expanded==null || resolved.compact==null)FeatureTrace.feature(SEARCH_KEY,Stage.MISSING,"search view roles incomplete",ROUTE)
            val create=owner.getDeclaredMethod("onCreateContent",LayoutInflater::class.java,ViewGroup::class.java,Bundle::class.java)
            require(View::class.java.isAssignableFrom(create.returnType))
            registrar.exact(create,ROUTE,"xh_home_header_create") { chain->
                val result=chain.proceed()
                if(main())FeatureFaultGuard.run(ROUTE) {
                    val fragment=chain.thisObject ?: return@run
                    val root=result as? View ?: return@run
                    retire(fragment)
                    val binding=Binding(WeakReference(root),resolved)
                    bindings[fragment]=binding
                    apply(fragment,binding)
                }
                result
            }
            val events=setOf("onResume","onVisible","onSeriesMallTabChange","onSearchCueWordRefresh","onVideoFeedScroll","onPerformTabChanged","onConfigurationChanged")
            owner.declaredMethods.filter { it.name in events && it.returnType==Void.TYPE && !Modifier.isStatic(it.modifiers) &&
                !Modifier.isAbstract(it.modifiers) && !it.isBridge && !it.isSynthetic }.forEach { method->
                registrar.exact(method,ROUTE,"xh_home_header_"+method.name) { chain->
                    val result=chain.proceed()
                    if(main())FeatureFaultGuard.run(ROUTE) { chain.thisObject?.let { fragment->bindings[fragment]?.let { apply(fragment,it) } } }
                    result
                }
            }
            registrar.exact(owner.getDeclaredMethod("onDestroyView"),ROUTE,"xh_home_header_destroy") { chain->
                if(main())FeatureFaultGuard.run(ROUTE) { chain.thisObject?.let(::retire) }
                chain.proceed()
            }
        }.onFailure { LogUtil.warn("首页顶部入口动态合同未匹配 "+it.javaClass.simpleName) }
    }
}
