package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MineMenuPolicy
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

/** Home has its own ordered Compose section list. Filter before the enum
 * dispatch and spacing calculation, leaving the manager and source intact. */
internal object HomeDrawerGame {
    const val PAGE="com.dragon.read.leftslidepage.VideoFeedTabLeftSlidePageKt"
    const val SECTION="com.dragon.read.leftslidepage.SidebarSectionType"
    const val ROUTE="home-drawer-sections"
    const val SETTING="mine_hide_game_center"
    private data class Binding(val method:Method,val game:Enum<*>)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun discovered(loader:ClassLoader)=NativeContractRegistry.get(loader,key)!=null

    fun accept(loader:ClassLoader,name:String):Boolean=runCatching {
        val page=Class.forName(PAGE,false,loader)
        val section=Class.forName(SECTION,false,loader)
        require(section.isEnum)
        val constants=section.enumConstants.orEmpty().filterIsInstance<Enum<*>>()
        require(constants.any { it.name=="RECENT_WATCH" } && constants.any { it.name=="FUNCTION_LIST" })
        val game=constants.single { it.name=="GAME" }
        val method=ClassMemberIndex.declaredMethods(page).single { method->
            val p=method.parameterTypes
            method.name==name && Modifier.isStatic(method.modifiers) && !method.isBridge &&
                !Modifier.isAbstract(method.modifiers) && method.returnType==Void.TYPE &&
                p.size==5 && p[0]==java.lang.Boolean.TYPE && p[1]==List::class.java &&
                p[2].name=="kotlin.jvm.functions.Function2" &&
                p[3].name.startsWith("androidx.compose.runtime.") && p[4]==Integer.TYPE
        }.apply { isAccessible=true }
        NativeContractRegistry.accept(loader,key,Binding(method,game))
    }.getOrDefault(false)

    fun filtered(items:List<*>,game:Enum<*>,selected:Set<String>):List<*> {
        val token=MineMenuPolicy.token(SETTING) ?:return items
        if(token !in selected || items.none { it===game } ||
            items.any { !game.declaringJavaClass.isInstance(it) })return items
        return NativeMenuFilter.filter(items,{ if(it===game)SETTING else null },{ it==SETTING }).items
    }

    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        val b=NativeContractRegistry.get(loader,key) ?:return
        val logged=AtomicBoolean()
        registrar.exact(b.method,ROUTE,"xh_home_drawer_game_section") { chain->
            val args=FeatureFaultGuard.prepare(ROUTE) {
                val source=chain.getArg(1) as? List<*> ?:return@prepare null
                val rows=filtered(source,b.game,MineUiCleaner.selection.drawer)
                if(rows===source)return@prepare null
                chain.args.toTypedArray().apply { this[1]=rows }
            }
            if(args==null)chain.proceed() else {
                val result=chain.proceed(args)
                FeatureFaultGuard.run(ROUTE) {
                    FeatureTrace.featureBatched(SETTING,FeatureTrace.Stage.APPLIED,"home GAME section filtered before composition",ROUTE)
                    if(logged.compareAndSet(false,true))LogUtil.info("首页三横线菜单 已在渲染前过滤 GAME 游戏中心")
                }
                result
            }
        }
    }
}
