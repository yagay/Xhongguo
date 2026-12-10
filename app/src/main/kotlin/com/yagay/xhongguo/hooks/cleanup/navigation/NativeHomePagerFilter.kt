package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlayerControlPolicy
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.ref.WeakReference
import java.lang.reflect.ParameterizedType

/** Official 7.4.7.67 DEX: SeriesMallFragment consumes a landing-cache model
 * before constructing the native ViewPager and a response model on updates.
 * Resolve by stable API, model types, generic signatures and validated runtime
 * lists. Never rewrite server responses, disk cache, account preferences or
 * fragment internals; only copy the presentation at its consumer boundary. */
internal object NativeHomePagerFilter {
    const val ROUTE="native-home-pager-filter"
    private const val OWNER="com.dragon.read.component.biz.impl.seriesmall.SeriesMallFragment"
    private const val CACHE="com.dragon.read.component.shortvideo.model.VideoFeedLandingCacheTabData"
    private const val RESPONSE="com.dragon.read.model.BookMallDefaultTabData"
    private const val ITEM="com.dragon.read.feed.bookmall.subtab.model.BookMallTabData"
    private const val TYPE="com.dragon.read.rpc.model.BookstoreTabType"
    private const val SOURCE="com.dragon.read.component.biz.impl.seriesmall.pagecomponent.action.SeriesMallTopTabCommitSource"
    private val registered=mutableSetOf<Method>()
    private data class ItemReader(val type:Class<*>,val id:Field,val title:Field)
    private data class Read(val item:ItemReader,val enumNames:Map<Int,String>)
    private data class Prepared(val value:Any,val plan:HomeTopTabPolicy.Plan)
    @Volatile private var settings: () -> Map<String, *> = { emptyMap<String, Any>() }
    private val plans=WeakIdentityStore<Any,HomeTopTabPolicy.Plan>()
    private var cachePlan:Pair<Long,HomeTopTabPolicy.Plan>?=null
    private val mainHandler=android.os.Handler(Looper.getMainLooper())
    private val labelsById=linkedMapOf<Int,String>()
    private fun field(c:Class<*>,name:String,type:Class<*>)=c.getDeclaredField(name).apply {
        require(this.type==type && !Modifier.isStatic(modifiers));isAccessible=true
    }
    private fun concrete(m:Method)=!Modifier.isAbstract(m.modifiers) && !Modifier.isStatic(m.modifiers) && !m.isBridge && !m.isSynthetic
    private fun selected():Set<String> {
        val p=RuntimeSettingsValues(settings())
        if(!p.getBoolean("master_on") || !p.getBoolean(PlayerControlPolicy.MASTER))return emptySet()
        return HomeTopTabPolicy.keys.filterTo(linkedSetOf()) { p.getBoolean(it) }
    }
    private fun tab(r:Read,id:Int,title:String?)=HomeTopTabPolicy.Tab(id,title ?: labelsById[id],r.enumNames[id])
    private fun readItems(r:Read,list:List<*>):List<HomeTopTabPolicy.Tab>? {
        if(list.any { it==null || it.javaClass!=r.item.type })return null
        return list.map { item->tab(r,r.item.id.getInt(item),r.item.title.get(item) as? String) }
    }
    private fun remember(tabs:List<HomeTopTabPolicy.Tab>) {
        for(t in tabs)if(!t.label.isNullOrBlank() && labelsById.size<256)labelsById[t.id]=t.label
    }
    private fun report(plan:HomeTopTabPolicy.Plan,stage:FeatureTrace.Stage,detail:String) {
        plan.removedKeys.forEach { FeatureTrace.featureBatched(it,stage,detail,ROUTE) }
        if(plan.retainedLast)FeatureTrace.route(ROUTE,FeatureTrace.Stage.BLOCKED,"all categories selected; retained one native page")
    }
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    private fun home(owner:Any):Boolean {
        if(!main())return false
        val activity=runCatching { owner.javaClass.getMethod("getActivity").invoke(owner) as? Activity }.getOrNull() ?: return false
        return !activity.isDestroyed && !activity.isFinishing && NativeMetadataAccess.extendsType(activity.javaClass,NativeBusinessResolver.MAIN)
    }
    private fun cacheCaller(loader:ClassLoader):Boolean {
        // The read may happen in the Fragment's initial construction or a
        // synthetic Runnable which captures that exact Fragment. No versioned
        // class name, generic global cache hook, or unrelated thread.
        if(!main() || selected().isEmpty())return false
        val stack=Thread.currentThread().stackTrace
        if(stack.any { it.className==OWNER && it.methodName=="onCreateContent" })return true
        return stack.asSequence().filter { it.methodName=="run" && !it.className.startsWith("android.") &&
            !it.className.startsWith("java.") }.take(8).any { frame->
            runCatching {
                val type=Class.forName(frame.className,false,loader)
                Runnable::class.java.isAssignableFrom(type) &&
                    type.declaredFields.count { !Modifier.isStatic(it.modifiers) && it.type.name==OWNER }==1
            }.getOrDefault(false)
        }
    }
    private fun cacheCopy(model:Any,r:Read):Prepared? {
        val c=model.javaClass
        if(c.name!=CACHE)return null
        val ids=field(c,"tabIds",List::class.java).get(model) as? List<*> ?: return null
        val names=field(c,"tabNames",List::class.java).get(model) as? List<*> ?: return null
        if(ids.size!=names.size || ids.any { it !is Int } || names.any { it !is String })return null
        val tabs=ids.indices.map { tab(r,ids[it] as Int,names[it] as String) };remember(tabs)
        val idx=field(c,"selectIndex",Integer.TYPE).getInt(model)
        val plan=HomeTopTabPolicy.plan(tabs,idx,selected()) ?: return null
        if(plan.removedIds.isEmpty()) { report(plan,FeatureTrace.Stage.BLOCKED,"cache");return null }
        val data=field(c,"bookMallTabDataList",List::class.java).get(model) as? List<*>
        val filteredData=if(data==null)null else {
            val typed=readItems(r,data) ?: return null
            if(typed.map { it.id }.distinct().size!=typed.size)return null
            data.filterIndexed { i,_->typed[i].id !in plan.removedIds }
        }
        val from=field(c,"cacheFrom",String::class.java).get(model)
        val ctor=c.getDeclaredConstructor(List::class.java,List::class.java,Integer.TYPE,List::class.java,String::class.java).apply { isAccessible=true }
        val copy=ctor.newInstance(plan.kept.map { ids[it] },plan.kept.map { names[it] },plan.selectedIndex,filteredData,from)
        val actual=field(c,"selectedTabId",java.lang.Integer::class.java).get(copy) as? Int
        if(actual!=null && actual!=plan.selectedId)return null
        return Prepared(copy,plan)
    }
    private fun responseCopy(model:Any,r:Read):Prepared? {
        val c=model.javaClass
        if(c.name!=RESPONSE)return null
        val items=field(c,"bookMallTabDataList",List::class.java)
        val source=items.get(model) as? List<*> ?: return null
        val tabs=readItems(r,source) ?: return null;remember(tabs)
        val index=field(c,"selectIndex",Integer.TYPE)
        val defaultType=field(c,"defaultTabType",Integer.TYPE)
        val plan=HomeTopTabPolicy.plan(tabs,index.getInt(model),selected()) ?: return null
        if(plan.removedIds.isEmpty()) { report(plan,FeatureTrace.Stage.BLOCKED,"response");return null }
        val fields=c.declaredFields.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
        // The response has a native no-argument constructor and mutable
        // serialized fields. Refuse a future immutable layout rather than
        // modify final fields or use unsafe allocation.
        if(fields.any { Modifier.isFinal(it.modifiers) })return null
        val copy=c.getDeclaredConstructor().newInstance()
        for(f in fields) { f.isAccessible=true;f.set(copy,f.get(model)) }
        items.set(copy,ArrayList(plan.kept.map { source[it] }))
        index.setInt(copy,plan.selectedIndex)
        if(defaultType.getInt(model) in plan.removedIds) {
            defaultType.setInt(copy,plan.selectedId)
            // Default content belongs to the previous tab; don't show it
            // under a different category. Reuse matching page data if known.
            val selectedItem=source[plan.kept[plan.selectedIndex]] ?: return null
            val template=selectedItem.javaClass.getDeclaredField("clientTemplate").apply { isAccessible=true }
            field(c,"defaultTabClientTemplate",template.type).set(copy,template.get(selectedItem))
            field(c,"defaultTabDataList",List::class.java).set(copy,emptyList<Any>())
        }
        return Prepared(copy,plan)
    }
    private data class PagerBinding(val ownerType:Class<*>,val pagerField:Field,val adapterType:Class<*>,
        val adapterOwner:Field,val adapterIds:Field,val adapterNames:Field,val getAdapter:Method,val getCount:Method)
    private var pagerBinding:PagerBinding?=null
    private fun genericListField(owner:Class<*>,element:Class<*>):Field=owner.declaredFields.single {
        !Modifier.isStatic(it.modifiers) && List::class.java.isAssignableFrom(it.type) &&
            (it.genericType as? ParameterizedType)?.actualTypeArguments?.singleOrNull()==element
    }.apply { isAccessible=true }
    private fun installPagerEvidence(loader:ClassLoader,registrar:NativeHookRegistrar,owner:Class<*>,r:Read) {
        runCatching {
            val pager=Class.forName("androidx.viewpager.widget.ViewPager",false,loader)
            val adapter=Class.forName("androidx.viewpager.widget.PagerAdapter",false,loader)
            val base=Class.forName("com.dragon.read.widget.tab.SlidingTabLayout\$h",false,loader)
            val pf=owner.declaredFields.single { !Modifier.isStatic(it.modifiers) && pager.isAssignableFrom(it.type) }.apply { isAccessible=true }
            val af=owner.declaredFields.single { !Modifier.isStatic(it.modifiers) && base.isAssignableFrom(it.type) }.apply { isAccessible=true }
            val at=af.type
            val ao=at.declaredFields.single { !Modifier.isStatic(it.modifiers) && it.type==owner }.apply { isAccessible=true }
            val ids=genericListField(base,java.lang.Integer::class.java)
            val names=genericListField(base,String::class.java)
            val get=pager.getMethod("getAdapter").apply { require(returnType==adapter) }
            val count=adapter.getMethod("getCount").apply { require(returnType==Integer.TYPE) }
            val bind=PagerBinding(owner,pf,at,ao,ids,names,get,count)
            pagerBinding=bind
            val method=pager.getMethod("setAdapter",adapter).apply { require(returnType==Void.TYPE) }
            registrar.exact(method,ROUTE,"xh_home_pager_actual_adapter") { chain ->
                val target=chain.thisObject
                val supplied=chain.getArg(0)
                val result=chain.proceed()
                if(main() && supplied!=null && at.isInstance(supplied))FeatureFaultGuard.run(ROUTE) {
                    val fragment=ao.get(supplied) ?: return@run
                    if(home(fragment) && pf.get(fragment)===target && get.invoke(target)===supplied) {
                        // Attach often happens after cache consumption and before
                        // the tab layout binds. Only certify the real adapter.
                        val pending=cachePlan
                        if(pending!=null && android.os.SystemClock.uptimeMillis()-pending.first in 0L..5000L &&
                            pending.second.remainingIds==(ids.get(supplied) as? List<*>)?.filterIsInstance<Int>()) {
                            plans[fragment]=pending.second;cachePlan=null
                        }
                        scheduleVerify(fragment,r)
                    }
                }
                result
            }
            val notify=adapter.getMethod("notifyDataSetChanged")
            registrar.exact(notify,ROUTE,"xh_home_pager_actual_notify") { chain ->
                val supplied=chain.thisObject
                val result=chain.proceed()
                if(main() && supplied!=null && at.isInstance(supplied))FeatureFaultGuard.run(ROUTE) {
                    ao.get(supplied)?.takeIf(::home)?.let { scheduleVerify(it,r) }
                }
                result
            }
        }.onFailure { LogUtil.warn("首页实际分页验证合同缺失 "+it.javaClass.simpleName) }
    }
    private fun scheduleVerify(fragment:Any,r:Read) {
        val weak=WeakReference(fragment)
        mainHandler.post {
            FeatureFaultGuard.run(ROUTE) {
                val owner=weak.get() ?: return@run
                if(!home(owner))return@run
                val b=pagerBinding ?: return@run
                if(!b.ownerType.isInstance(owner))return@run
                val pager=b.pagerField.get(owner) ?: return@run
                val adapter=b.getAdapter.invoke(pager) ?: return@run
                if(!b.adapterType.isInstance(adapter) || b.adapterOwner.get(adapter)!==owner)return@run
                val ids=b.adapterIds.get(adapter) as? List<*> ?: return@run
                val names=b.adapterNames.get(adapter) as? List<*> ?: return@run
                val count=b.getCount.invoke(adapter) as? Int ?: return@run
                if(count!=ids.size || names.size!=ids.size || ids.any { it !is Int } || names.any { it !is String })return@run
                val tabs=ids.indices.map { tab(r,ids[it] as Int,names[it] as String) };remember(tabs)
                val enabled=selected()
                val stillPresent=tabs.mapNotNull(HomeTopTabPolicy::key).filter { it in enabled }.toSet()
                val plan=plans[owner]
                // The intentional last-page exception is not a failure.
                val allowedLast=plan?.retainedLast==true && count==1 && ids.singleOrNull()==plan.selectedId
                if(!allowedLast)for(key in stillPresent)
                    FeatureTrace.featureBatched(key,FeatureTrace.Stage.MISSING,"native pager still contains selected category; count=$count",ROUTE)
                if(plan!=null && plan.removedIds.none { it in ids } && count>0 && plan.remainingIds.all { it in ids }) {
                    val verified=plan.removedKeys.filter { it in enabled && it !in stillPresent }
                    for(key in verified)FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"actual ViewPager adapter excludes category; count=$count",ROUTE)
                }
                LogUtil.info("首页分页实际验证: count=$count ids=$ids remainingHidden=$stillPresent retainedLast=$allowedLast")
            }
        }
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,read:()->Map<String,*>) {
        settings=read
        runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(OWNER);val cache=load(CACHE);val response=load(RESPONSE);val item=load(ITEM)
            val enum=load(TYPE);require(enum.isEnum)
            val value=enum.getMethod("getValue").apply { require(returnType==Integer.TYPE) }
            val r=Read(ItemReader(item,field(item,"tabType",Integer.TYPE),field(item,"tabName",String::class.java)),
                enum.enumConstants.orEmpty().associate { (value.invoke(it) as Int) to (it as Enum<*>).name })
            runCatching {
            val responseMethod=owner.declaredMethods.single { concrete(it) && it.returnType==Void.TYPE &&
                it.parameterTypes.toList()==listOf(response) }
            registrar.exact(responseMethod,ROUTE,"xh_home_pager_response") { chain ->
                val fragment=chain.thisObject
                val prepared=FeatureFaultGuard.prepare(ROUTE) {
                    if(fragment==null || !home(fragment) || selected().isEmpty())null
                    else chain.getArg(0)?.let { responseCopy(it,r) }
                }
                if(prepared==null)chain.proceed() else {
                    if(fragment!=null)plans[fragment]=prepared.plan
                    val result=chain.proceed(arrayOf<Any?>(prepared.value))
                    if(fragment!=null)scheduleVerify(fragment,r)
                    report(prepared.plan,FeatureTrace.Stage.TRIGGERED,"native response presentation filtered")
                    result
                }
            }
            LogUtil.info("首页分页响应合同: "+responseMethod.toGenericString())
            }.onFailure { LogUtil.warn("首页分页响应合同未匹配 "+it.javaClass.simpleName) }
            // Resolve the real cache implementation from the public SDK getter.
            // Hook the unique no-argument cache read immediately, before it
            // returns to the caller and before ViewPager is constructed.
            runCatching {
            val api=load("com.dragon.read.component.shortvideo.impl.NsShortVideoImpl")
            val getHelper=api.getMethod("getVideoFeedLandingCacheHelper")
            val helper=getHelper.returnType
            val cacheRead=helper.methods.single { it.parameterCount==0 && it.returnType==cache }
            registrar.exact(getHelper,ROUTE,"xh_home_pager_cache_provider") { chain ->
                val result=chain.proceed()
                if(result!=null && helper.isInstance(result))FeatureFaultGuard.run(ROUTE) {
                    val method=result.javaClass.getMethod(cacheRead.name)
                    if(method !in registered && concrete(method) && method.returnType==cache) {
                        if(registrar.exact(method,ROUTE,"xh_home_pager_cache_read") { inner->
                            val original=inner.proceed()
                            val replacement=FeatureFaultGuard.prepare(ROUTE) {
                                if(original==null || !cacheCaller(loader))null else cacheCopy(original,r)
                            }
                            if(replacement==null)original else {
                                cachePlan=android.os.SystemClock.uptimeMillis() to replacement.plan
                                report(replacement.plan,FeatureTrace.Stage.TRIGGERED,"native cache presentation filtered")
                                replacement.value
                            }
                        })registered.add(method)
                    }
                }
                result
            }
            LogUtil.info("首页分页缓存合同: "+cacheRead.toGenericString())
            }.onFailure { LogUtil.warn("首页分页缓存合同未匹配 "+it.javaClass.simpleName) }
            // The final native pager publication carries integer tab IDs and
            // its selected index. Reconcile these again; report only observed
            // publication, not a successful label hide.
            runCatching {
            val commitSource=load(SOURCE)
            val commit=owner.declaredMethods.single { concrete(it) && it.returnType==Void.TYPE &&
                it.parameterTypes.toList()==listOf(commitSource,List::class.java,Integer.TYPE,String::class.java,
                    String::class.java,String::class.java,response) }
            registrar.exact(commit,ROUTE,"xh_home_pager_commit") { chain ->
                val fragment=chain.thisObject
                val ids=chain.getArg(1) as? List<*>
                val idx=chain.getArg(2) as? Int
                val prepared=FeatureFaultGuard.prepare(ROUTE) {
                    if(fragment==null || !home(fragment) || ids==null || idx==null || ids.any { it !is Int })return@prepare null
                    val original=chain.getArg(6)
                    val tabs=ids.map { tab(r,it as Int,null) }
                    val plan=HomeTopTabPolicy.plan(tabs,idx,selected()) ?: return@prepare null
                    if(plan.removedIds.isEmpty()) { report(plan,FeatureTrace.Stage.BLOCKED,"commit");return@prepare null }
                    val args=chain.args.toTypedArray()
                    args[1]=ArrayList(plan.kept.map { ids[it] });args[2]=plan.selectedIndex
                    if(original!=null) {
                        val filtered=responseCopy(original,r)
                        if(filtered!=null)args[6]=filtered.value
                    }
                    args to plan
                }
                if(prepared==null)chain.proceed() else {
                    if(fragment!=null)plans[fragment]=prepared.second
                    val result=chain.proceed(prepared.first)
                    if(fragment!=null)scheduleVerify(fragment,r)
                    report(prepared.second,FeatureTrace.Stage.TRIGGERED,"native pager publication filtered")
                    result
                }
            }
            LogUtil.info("首页分页提交合同: "+commit.toGenericString())
            }.onFailure { LogUtil.warn("首页分页提交合同未匹配 "+it.javaClass.simpleName) }
            installPagerEvidence(loader,registrar,owner,r)
        }.onFailure { LogUtil.warn("首页分页动态合同未完整绑定 "+it.javaClass.simpleName+": "+it.message) }
    }
}
