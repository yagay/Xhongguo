package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Modifier

/** Independent native home pager and bottom-tab badge ports. */
internal object NativeHomeNavigation {
    private const val BADGE="native-mine-badge"
    private const val BADGE_KEY="player_control_home_red_dot"
    private const val BAR="com.dragon.read.widget.BottomTabBarLayout"
    private const val TAB="com.dragon.read.rpc.model.BottomTabBarItemType"
    private fun badgeViews(bar:View):List<View> = runCatching {
        val list=bar.javaClass.getMethod("getTabButtonList").invoke(bar) as? List<*> ?: return@runCatching emptyList()
        list.mapNotNull { button ->
            if(button==null)return@mapNotNull null
            val cls=button.javaClass
            val getter=cls.methods.filter { it.parameterCount==0 && it.returnType.name==TAB }.singleOrNull() ?: return@mapNotNull null
            if((getter.invoke(button) as? Enum<*>)?.name!="MyProfile")return@mapNotNull null
            val root=cls.getMethod("getView").invoke(button) as? View ?: return@mapNotNull null
            // DEX classes13: ex7.j.b() reads n visibility, p(boolean) writes n visibility.
            // Require the complete verified physical shape, not a generic red View.
            val declaring=generateSequence(cls) { it.superclass }.firstOrNull { it.name=="ex7.j" } ?: return@mapNotNull null
            require(declaring.getDeclaredMethod("b").returnType==Boolean::class.javaPrimitiveType &&
                declaring.getDeclaredMethod("p",Boolean::class.javaPrimitiveType!!).returnType==Void.TYPE)
            val field=declaring.getDeclaredField("n").apply { require(type==View::class.java && !Modifier.isStatic(modifiers));isAccessible=true }
            val badge=field.get(button) as? View ?: return@mapNotNull null
            badge.takeIf { it!==root && UiTraversalEngine.contains(root,it) && !it.isClickable }
        }
    }.getOrDefault(emptyList())
    private fun applyBadge(bar:View,enabled:Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        if(!enabled) {
            ViewMutationRegistry.snapshot(BADGE).forEach { v->ViewMutationRegistry.release(v,BADGE) { v.visibility=it } }
            return
        }
        for(v in badgeViews(bar)) {
            if(v.visibility==View.VISIBLE) {
                ViewMutationRegistry.hide(v,BADGE) { v.visibility=it }
                if(v.visibility!=View.VISIBLE)FeatureTrace.featureBatched(BADGE_KEY,FeatureTrace.Stage.APPLIED,"MyProfile native badge hidden",BADGE)
            }
        }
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
        NativeHomePagerFilter.install(loader,registrar,read)
        runCatching {
            val bar=Class.forName(BAR,false,loader)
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
