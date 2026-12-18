package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Modifier

/** Used before asynchronous DEX discovery. The inner root must belong
 * to the current MyProfile control and contain the plain, inert dot. */
internal object MineDotShape {
    fun accepts(sameRoot:Boolean,nestedRoot:Boolean,ownsLeaf:Boolean,plain:Boolean,interactive:Boolean)=
        (sameRoot || nestedRoot) && ownsLeaf && plain && !interactive
}

/** Independent native home pager and bottom-tab badge ports. */
internal object NativeHomeNavigation {
    private const val BADGE="native-mine-badge"
    private const val BADGE_KEY="player_control_home_red_dot"
    private const val BAR="com.dragon.read.widget.BottomTabBarLayout"
    private const val TAB="com.dragon.read.rpc.model.BottomTabBarItemType"
    private val owners=WeakIdentityStore<View,java.lang.ref.WeakReference<View>>()
    private val badgeBars=WeakIdentityStore<View,Unit>()
    fun refreshBoundBadges(enabled:Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        for(bar in badgeBars.keys())if(bar.isAttachedToWindow)applyBadge(bar,enabled)
    }
    private var lastEvidence=""
    private var lastStructure=""
    private fun badgeViews(bar:View):List<View> = runCatching {
        val list=bar.javaClass.getMethod("getTabButtonList").invoke(bar) as? List<*> ?: return@runCatching emptyList()
        list.mapNotNull { button ->
            if(button==null)return@mapNotNull null
            val cls=button.javaClass
            val getter=cls.methods.filter { it.parameterCount==0 && it.returnType.name==TAB && !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic }.singleOrNull() ?: return@mapNotNull null
            if((getter.invoke(button) as? Enum<*>)?.name!="MyProfile")return@mapNotNull null
            val root=cls.getMethod("getView").invoke(button) as? View ?: return@mapNotNull null
            if(root===bar || !UiTraversalEngine.contains(bar,root))return@mapNotNull null
            // The button may return an outer profile wrapper while its base
            // class still owns the actual badge. Use the verified setter field.
            val exact=NativeMineBadgePorts.confirmedDot(button)
            if(exact!=null && exact!==root && exact.javaClass==View::class.java &&
                !exact.isClickable && !exact.isFocusable && UiTraversalEngine.contains(root,exact))
                return@mapNotNull listOf(exact)
            // Prefer explicit semantic badge resources/types bound to this native tab.
            val fields=generateSequence<Class<*>>(cls) { it.superclass }.flatMap { it.declaredFields.asSequence() }
                .filter { !Modifier.isStatic(it.modifiers) && View::class.java.isAssignableFrom(it.type) }
                .mapNotNull { field->runCatching { field.isAccessible=true;field.get(button) as? View }.getOrNull() }
                .filter { it!==root && UiTraversalEngine.contains(root,it) }.distinct().toList()
            val children=UiTraversalEngine.collect(root,100).filter { it!==root }
            val semantic=(fields+children).distinct().filter { v->
                val name=ResourceNameIndex.entry(v).orEmpty().lowercase(java.util.Locale.ROOT)
                val type=v.javaClass.simpleName.lowercase(java.util.Locale.ROOT)
                listOf("badge","red_dot","reddot","red_point","redpoint","unread_dot","unread_count","notice_dot","message_dot","msg_dot","notification_dot").any { name.contains(it) || type.contains(it.replace("_","")) }
                    && !v.isClickable && !v.isFocusable
            }
            if(semantic.isNotEmpty())return@mapNotNull semantic
            // Resolve the native bottom-button shape without obfuscated names.
            // Require one root View field and one non-clickable plain leaf.
            val candidates=generateSequence<Class<*>>(cls) { it.superclass }.mapNotNull { owner->
                val fs=owner.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
                val views=fs.filter { it.type==View::class.java }
                if(views.size!=2 || fs.count { it.type==android.widget.ImageView::class.java }<2 ||
                    fs.none { it.type==android.widget.FrameLayout::class.java } ||
                    fs.none { android.widget.TextView::class.java.isAssignableFrom(it.type) })return@mapNotNull null
                val values=views.map { it.isAccessible=true;it.get(button) as? View }
                val base=values.filterIsInstance<android.view.ViewGroup>().singleOrNull() ?:return@mapNotNull null
                val dot=values.singleOrNull { it!=null && it!==base } ?:return@mapNotNull null
                dot.takeIf { MineDotShape.accepts(base===root,UiTraversalEngine.contains(root,base),
                    UiTraversalEngine.contains(base,it),it.javaClass==View::class.java,it.isClickable || it.isFocusable) }
            }.distinct().toList()
            // A generic background-bearing leaf is not sufficient badge evidence.
            val confirmed=candidates.singleOrNull()
            if(confirmed==null) {
                val detail=cls.name+" fields="+fields.joinToString(",") { it.javaClass.name+":"+ResourceNameIndex.entry(it) }+" children="+children.joinToString(",") { it.javaClass.name+":"+ResourceNameIndex.entry(it) }
                if(lastStructure!=detail) { lastStructure=detail;LogUtil.info("我的导航角标结构: "+detail) }
            }
            listOfNotNull(confirmed)
        }.flatten().distinct()
    }.getOrDefault(emptyList())
    private fun applyBadge(bar:View,enabled:Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        if(!enabled) {
            ViewMutationRegistry.snapshot(BADGE).forEach { v->ViewMutationRegistry.release(v,BADGE) { v.visibility=it } }
            return
        }
        badgeBars[bar]=Unit
        badgeBars.trimOldest(8)
        val matches=badgeViews(bar)
        ViewMutationRegistry.snapshot(BADGE).filter { owners[it]?.get()===bar && it !in matches }.forEach { v->
            ViewMutationRegistry.release(v,BADGE) { v.visibility=it };owners.remove(v)
        }
        val evidence=matches.joinToString(";") { it.javaClass.name+":"+ResourceNameIndex.entry(it) }
        if(lastEvidence!=(if(matches.isEmpty())"missing" else evidence)) {
            lastEvidence=if(matches.isEmpty())"missing" else evidence
            LogUtil.info("我的导航红点: native matches="+matches.size+" components="+evidence)
        }
        if(matches.isEmpty()) {
            FeatureTrace.featureBatched(BADGE_KEY,FeatureTrace.Stage.MISSING,"native MyProfile badge shape not confirmed",BADGE)
            return
        }
        for(v in matches) {
            owners[v]=java.lang.ref.WeakReference(bar)
            ViewMutationRegistry.hide(v,BADGE) { v.visibility=it }
            if(ViewMutationRegistry.desired(v)==View.VISIBLE && v.visibility==View.GONE)
                FeatureTrace.featureBatched(BADGE_KEY,FeatureTrace.Stage.APPLIED,"MyProfile native badge hidden",BADGE)
        }
    }
    fun recordVisibility(view:View,requested:Int,actual:Int) {
        if(requested==View.VISIBLE && actual==View.GONE && view.visibility==View.GONE && ViewMutationRegistry.owns(view,BADGE))
            FeatureTrace.featureBatched(BADGE_KEY,FeatureTrace.Stage.APPLIED,"native badge rebind constrained",BADGE)
    }
    fun refreshBadge(activity:Activity?,enabled:Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        if(!enabled) {
            ViewMutationRegistry.snapshot(BADGE).forEach { v->ViewMutationRegistry.release(v,BADGE) { v.visibility=it } };return
        }
        if(activity==null || activity.isFinishing || activity.isDestroyed)return
        UiTraversalEngine.collect(activity.window.decorView,1500).filter { NativeMetadataAccess.extendsType(it.javaClass,BAR) }.forEach { applyBadge(it,true) }
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,read:()->Map<String,*>,badgeEnabled:()->Boolean) {
        NativeMineBadgeAction.install(registrar,badgeEnabled)
        NativeMineBadgePorts.install(registrar,badgeEnabled)
        NativeHomePagerFilter.install(loader,registrar,read)
        NativeHomeHeaderCleaner.install(loader,registrar)
        NativeBottomTabCleaner.install(loader,registrar)
        runCatching {
            val bar=Class.forName(BAR,false,loader)
            val measure=bar.getDeclaredMethod("onMeasure",Integer.TYPE,Integer.TYPE)
            registrar.exact(measure,BADGE,"xh_mine_badge_measure") { chain ->
                FeatureFaultGuard.run(BADGE) { (chain.thisObject as? View)?.let { applyBadge(it,badgeEnabled()) } }
                chain.proceed()
            }
            val layout=bar.getDeclaredMethod("onLayout",Boolean::class.javaPrimitiveType!!,Integer.TYPE,Integer.TYPE,Integer.TYPE,Integer.TYPE)
            require(bar.getMethod("getTabButtonList").returnType==List::class.java)
            registrar.exact(layout,BADGE,"xh_mine_badge_layout") { chain ->
                val result=chain.proceed()
                FeatureFaultGuard.run(BADGE) { (chain.thisObject as? View)?.let { applyBadge(it,badgeEnabled()) } }
                result
            }
        }.onFailure { LogUtil.warn("我的红点合同未匹配 "+it.javaClass.simpleName) }
    }
}
