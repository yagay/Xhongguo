package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.SurfaceAllowlist
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Native tab buttons are independent of playback and of the number of visible tabs.
 * Preserve the host list/selection and never remove a fragment or change its index. */
internal object NativeBottomTabCleaner {
    private const val BAR="com.dragon.read.widget.BottomTabBarLayout"
    private const val TAB="com.dragon.read.rpc.model.BottomTabBarItemType"
    private const val ROUTE="native-bottom-tab-cleanup"
    private val enumKeys=mapOf("VideoSeriesFeedTab" to "player_control_home_home_nav","BookStore" to "player_control_home_theater_nav","MyProfile" to "player_control_home_mine_nav")
    val keys=enumKeys.values.toSet()
    val mallOwner=UiVisibilityOwner("shopping-tab")
    @Volatile private var hideMall=false
    @Volatile private var allowlist=false
    /** Seed from the same preference revision before the first Activity can
     * create its bar. Do not traverse or mutate any view on the loader thread. */
    fun seed(values:RuntimeSettingsValues,settings:RuntimeFeatureSettings) {
        hideMall=settings.master && settings.shoppingMall
        restorePause=settings.restorePause
        selection=initialSelection(values,settings.master)
        allowlist=settings.master && values.getBoolean(SurfaceAllowlist.Region.BOTTOM.mode,false)
    }
    fun initialSelection(values:RuntimeSettingsValues,master:Boolean):Set<String> {
        if(!master)return emptySet()
        return when {
            values.getBoolean(SurfaceAllowlist.Region.BOTTOM.mode,false) ->
                keys.filterTo(linkedSetOf()) { !values.getBoolean(SurfaceAllowlist.key(it),false) }
            values.navigationEnabled() -> keys.filterTo(linkedSetOf()) { values.getBoolean(it,false) }
            else -> emptySet()
        }
    }
    private val bars=WeakIdentityStore<View,Unit>()
    private val owners=WeakIdentityStore<View,java.lang.ref.WeakReference<View>>()
    private val semantics=WeakIdentityStore<View,Map<String,String>>()
    private data class Access(val role:Method,val view:Method,val title:Method?)
    private val access=object:LinkedHashMap<Class<*>,Access?>(16,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Access?>)=size>48
    }
    @Volatile private var selection=emptySet<String>()
    @Volatile private var restorePause=false
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    private fun token(key:String)=ROUTE+":"+key
    private fun resolve(c:Class<*>):Access? {
        if(access.containsKey(c))return access[c]
        val value=runCatching {
            val methods=c.methods.filter { !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic && it.parameterCount==0 }
            val role=methods.single { it.returnType.name==TAB }
            val view=methods.single { it.name=="getView" && View::class.java.isAssignableFrom(it.returnType) }
            val title=methods.singleOrNull { TextView::class.java.isAssignableFrom(it.returnType) }
            Access(role,view,title)
        }.getOrNull()
        access[c]=value
        return value
    }
    private data class Button(val type:String,val root:View,val label:String?)
    private fun buttons(bar:View):List<Button> = runCatching {
        val list=bar.javaClass.getMethod("getTabButtonList").invoke(bar) as? List<*> ?: return@runCatching emptyList()
        val remembered=semantics[bar].orEmpty().toMutableMap()
        val items=list.mapNotNull { item->
            if(item==null)return@mapNotNull null
            val a=resolve(item.javaClass) ?: return@mapNotNull null
            val type=(a.role.invoke(item) as? Enum<*>)?.name ?: return@mapNotNull null
            val view=a.view.invoke(item) as? View ?: return@mapNotNull null
            if(view===bar || !UiTraversalEngine.contains(bar,view))return@mapNotNull null
            // Display title is not read when deciding native navigation identity.
            val known=when(type) {"MyProfile"->"我的";"ShopMall"->"商城";"LuckyBenefit"->"赚钱";"VideoSeriesFeedTab"->"首页";"BookStore"->"剧场";else->null}
            // BookStore/VideoSeriesFeedTab roles may be relabeled by official experiments.
            // Bind the live native enum to its own title, never infer from position or count.
            val label=known
            if(label!=null)remembered[type]=label
            Button(type,view,label)
        }
        semantics[bar]=remembered
        items
    }.getOrDefault(emptyList())
    fun labels(bar:ViewGroup):List<Pair<View,String>> {
        if(!main() || !NativeMetadataAccess.extendsType(bar.javaClass,BAR))return emptyList()
        return buttons(bar).mapNotNull { button->button.label?.let { button.root to it } }
    }
    private fun allowed(bar:View)=!ControlRevealController.revealed() &&
        !(restorePause && NativePlaybackSession.pausedFor(MessagePageBoundary.activity(bar.context))==true)
    private fun release(key:String,v:View) {
        if(ViewMutationRegistry.release(v,token(key)) { v.visibility=it })
            FeatureTrace.featureBatched(key,Stage.RESTORED,"native bottom tab restored",ROUTE)
    }
    private fun apply(bar:View) {
        if(!main())return
        val items=buttons(bar)
        val active=if(allowed(bar))selection else emptySet()
        // Mall has an independent switch and the same owner as the later
        // navigation scan, so restoring it cannot leave a second GONE claim.
        val mall=items.singleOrNull { it.type=="ShopMall" }?.root
        if(mall!=null) {
            if(hideMall && items.any { it.root!==mall && (it.root.visibility==View.VISIBLE || ViewMutationRegistry.owns(it.root)) }) {
                val before=mall.visibility
                if(before!=View.GONE || !mallOwner.owns(mall))mallOwner.hide(mall)
                if(before==View.VISIBLE && mall.visibility==View.GONE)
                    FeatureTrace.featureBatched("disable_shopping_mall",Stage.APPLIED,"native ShopMall hidden before layout",ROUTE)
            } else if(mallOwner.owns(mall))mallOwner.restore(mall)
        }
        val targets=items.mapNotNull { button->enumKeys[button.type]?.takeIf { it in active }?.let { button.root to it } }.toMap()
        // Do not count a previously module-hidden core tab as natively absent.
        val core=items.filter { enumKeys[it.type]!=null && (it.root in targets || it.root.visibility==View.VISIBLE ||
            enumKeys[it.type]?.let { key->ViewMutationRegistry.owns(it.root,token(key)) }==true) }
        val retainCore=allowlist && core.isNotEmpty() && core.all { it.root in targets }
        val allHidden=retainCore || items.isNotEmpty() && items.all { it.root in targets || it.root.visibility!=View.VISIBLE }
        val retained=if(allHidden) {
            targets.keys.firstOrNull { target->core.any { it.root===target && it.type=="VideoSeriesFeedTab" } }
                ?: items.firstOrNull { it.root in targets }?.root
        } else null
        val effective=if(retained!=null)targets.filterKeys { it!==retained } else targets
        for(key in keys) {
            val owned=ViewMutationRegistry.snapshot(token(key)).filter { owners[it]?.get()===bar || UiTraversalEngine.contains(bar,it) }
            owned.filter { effective[it]!=key }.forEach { release(key,it);owners.remove(it) }
            if(key in active && effective.values.none { it==key })
                FeatureTrace.featureBatched(key,if(allHidden)Stage.BLOCKED else Stage.MISSING,"native tab not confirmed or retained last",ROUTE)
        }
        for((view,key) in effective) {
            val before=view.visibility
            owners.put(view,java.lang.ref.WeakReference(bar))
            ViewMutationRegistry.hide(view,token(key)) { view.visibility=it }
            if(before==View.VISIBLE && view.visibility==View.GONE)
                FeatureTrace.featureBatched(key,Stage.APPLIED,"native enum tab hidden before layout",ROUTE)
        }
    }
    fun configure(selected:Set<String>,pause:Boolean,allowlistMode:Boolean=false) {
        allowlist=allowlistMode
        selection=selected.intersect(keys);restorePause=pause
        if(main())refresh() else Handler(Looper.getMainLooper()).post { refresh() }
    }
    fun refresh() {
        if(!main())return
        for(key in keys)if(key !in selection || ControlRevealController.revealed())
            ViewMutationRegistry.snapshot(token(key)).forEach { release(key,it) }
        for(bar in bars.keys())FeatureFaultGuard.run(ROUTE) { apply(bar) }
    }
    fun recordVisibility(view:View,requested:Int,actual:Int) {
        if(requested!=View.VISIBLE || actual!=View.GONE || view.visibility!=View.GONE)return
        for(key in keys)if(ViewMutationRegistry.owns(view,token(key)))
            FeatureTrace.featureBatched(key,Stage.APPLIED,"native tab rebind constrained",ROUTE)
    }
    /** Apply only to a proven factory result and only if another visible native
     * destination already exists. Full reconciliation before measure stays authoritative. */
    fun created(parent:ViewGroup,type:Enum<*>,item:Any) {
        if(!main() || !NativeMetadataAccess.extendsType(parent.javaClass,BAR) || !allowed(parent) ||
            MessagePageBoundary.protected(MessagePageBoundary.activity(parent.context)))return
        val key=enumKeys[type.name] ?:return
        if(key !in selection)return
        val access=resolve(item.javaClass) ?:return
        if((access.role.invoke(item) as? Enum<*>)?.name!=type.name)return
        val view=access.view.invoke(item) as? View ?:return
        if(view===parent || (view.parent!=null && !UiTraversalEngine.contains(parent,view)))return
        if(buttons(parent).none { it.root!==view && it.root.visibility==View.VISIBLE &&
            !(hideMall && it.type=="ShopMall") && (!allowlist || enumKeys[it.type]!=null) &&
            enumKeys[it.type] !in selection })return
        bars[parent]=Unit;owners[view]=java.lang.ref.WeakReference(parent)
        val before=view.visibility
        ViewMutationRegistry.hide(view,token(key)) { view.visibility=it }
        if(before==View.VISIBLE && view.visibility==View.GONE)
            FeatureTrace.featureBatched(key,Stage.APPLIED,"native factory result hidden before layout",ROUTE)
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        NativeBottomTabFactory.install(registrar)
        runCatching {
            val c=Class.forName(BAR,false,loader)
            require(c.getMethod("getTabButtonList").returnType==List::class.java)
            val measure=c.getDeclaredMethod("onMeasure",Integer.TYPE,Integer.TYPE)
            registrar.exact(measure,ROUTE,"xh_bottom_tabs_before_measure") { chain->
                if(main())FeatureFaultGuard.run(ROUTE) {
                    val bar=chain.thisObject as? View ?: return@run
                    bars[bar]=Unit
                    if(hideMall || mallOwner.active() || selection.isNotEmpty() || keys.any { ViewMutationRegistry.active(token(it)) })apply(bar)
                }
                chain.proceed()
            }
            // Both audited APKs append to getTabButtonList and add the view
            // synchronously. Reconcile the full set after every append, before
            // the next traversal, even on the very first uncached launch.
            val append=ClassMemberIndex.declaredMethods(c).singleOrNull { method->
                !Modifier.isStatic(method.modifiers) && !Modifier.isAbstract(method.modifiers) &&
                    !method.isSynthetic && !method.isBridge && method.returnType==Void.TYPE &&
                    method.parameterCount==1 && method.parameterTypes[0].isInterface &&
                    resolve(method.parameterTypes[0])!=null
            }
            if(append!=null)registrar.exact(append,"native-bottom-tab-append","xh_tabs_before_first_frame") { chain->
                val result=chain.proceed()
                if(main() && (hideMall || selection.isNotEmpty()))FeatureFaultGuard.run(ROUTE) {
                    val bar=chain.thisObject as? View ?:return@run
                    bars[bar]=Unit
                    apply(bar)
                }
                result
            }
        }.onFailure { LogUtil.warn("原生底部导航合同未匹配 "+it.javaClass.simpleName) }
    }
}
