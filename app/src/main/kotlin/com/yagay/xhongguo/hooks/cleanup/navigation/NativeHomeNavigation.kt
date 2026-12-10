package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlayerControlPolicy
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Modifier

/** APK-backed navigation models. Match public serialized fields, typed enum
 * identities and exact constructors. Never remove an unknown tab or the final tab. */
internal object NativeHomeNavigation {
    private const val TOP="native-home-top-tabs"
    private const val BADGE="native-mine-badge"
    private const val BADGE_KEY="player_control_home_red_dot"
    private const val BAR="com.dragon.read.widget.BottomTabBarLayout"
    private const val TAB="com.dragon.read.rpc.model.BottomTabBarItemType"
    private val models=listOf("com.dragon.read.rpc.model","com.dragon.read.rpc.xianning.model",
        "com.bytedance.kmp.reading.community.model","com.bytedance.kmp.reading.model.api_virtual_ssrpcapi",
        "com.bytedance.kmp.reading.model.toutiao_muye_app_node")
    private val labels=mapOf("合集" to "album_tab","关注" to "follow_tab","漫剧" to "comic_tab","真人剧" to "real_tab","推荐" to "recommend_tab")
    private val enums=mapOf("real_person_feed" to "real_tab","real_person_series" to "real_tab","motion_comic_feed" to "comic_tab","follow_feed" to "follow_tab")
    private fun option(label:String?,enumName:String?)=(labels[label] ?: enums[enumName])?.let { "player_control_home_$it" }
    private fun bindTop(loader:ClassLoader,registrar:NativeHookRegistrar,read:()->Map<String,*>,prefix:String) {
        val model=Class.forName("$prefix.VideoSeriesFeedTopTabData",false,loader)
        val landing=model.getDeclaredField("landingTabType")
        val enum=landing.type
        require(enum.isEnum)
        val listField=model.getDeclaredField("tabItem")
        require(listField.type==List::class.java)
        val item=(listField.genericType as ParameterizedType).actualTypeArguments.single() as Class<*>
        val title=item.getDeclaredField("title").apply { require(type==String::class.java);isAccessible=true }
        val type=item.getDeclaredField("tabType").apply { require(this.type==Integer.TYPE);isAccessible=true }
        val custom=model.getDeclaredField("customLandingTabTypes")
        require(custom.type==List::class.java && model.getDeclaredField("migrationTopTabEnable").type==Boolean::class.javaPrimitiveType &&
            model.getDeclaredField("topTabExtra").type==String::class.java)
        val value=enum.getMethod("getValue").apply { require(returnType==Integer.TYPE) }
        val byId=enum.enumConstants.associateBy { value.invoke(it) as Int }
        val plain=listOf(Boolean::class.javaPrimitiveType!!,enum,List::class.java,List::class.java,String::class.java)
        val constructors=model.declaredConstructors.mapNotNull { ctor ->
            val args=ctor.parameterTypes.toList()
            when {
                args==plain -> ctor to 0
                args.size==7 && args.first()==Integer.TYPE && args.subList(1,6)==plain &&
                    args.last().name=="kotlinx.serialization.internal.SerializationConstructorMarker" -> ctor to 1
                else -> null
            }
        }
        require(constructors.isNotEmpty())
        for((ctor,offset) in constructors)registrar.exact(ctor,TOP,"xh_top_model_${prefix.hashCode()}_$offset") { chain ->
            val prepared=FeatureFaultGuard.prepare(TOP) {
                val prefs=RuntimeSettingsValues(read())
                if(!prefs.getBoolean("master_on") || !prefs.getBoolean(PlayerControlPolicy.MASTER))return@prepare null
                val source=chain.getArg(offset+3) as? List<*> ?: return@prepare null
                if(source.size<2 || source.any { it==null || it.javaClass!=item })return@prepare null
                fun id(v:Any?)=type.get(v) as Int
                fun key(v:Any?)=option(title.get(v) as? String,(byId[id(v)] as? Enum<*>)?.name)
                val removed=source.filter { key(it)?.let { setting->prefs.getBoolean(setting) }==true }
                if(removed.isEmpty() || removed.size==source.size)return@prepare null
                val filtered=source.filterNot { it in removed }
                val removedIds=removed.map(::id).toSet()
                val args=chain.args.toTypedArray()
                val previous=args[offset+1]
                if(previous!=null && (value.invoke(previous) as? Int) in removedIds) {
                    val replacement=filtered.firstNotNullOfOrNull { byId[id(it)] } ?: return@prepare null
                    args[offset+1]=replacement
                }
                val landings=args[offset+2] as? List<*>
                if(landings!=null && landings.all { enum.isInstance(it) })
                    args[offset+2]=landings.filterNot { (value.invoke(it) as? Int) in removedIds }
                args[offset+3]=ArrayList(filtered)
                args to removed.mapNotNull(::key).distinct()
            }
            if(prepared==null)chain.proceed() else {
                val result=chain.proceed(prepared.first)
                prepared.second.forEach { FeatureTrace.featureBatched(it,FeatureTrace.Stage.APPLIED,"native top tab model removed",TOP) }
                result
            }
        }
    }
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
        for(prefix in models)runCatching { bindTop(loader,registrar,read,prefix) }
            .onFailure { LogUtil.warn("顶部分类合同未匹配 "+prefix+" "+it.javaClass.simpleName) }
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
