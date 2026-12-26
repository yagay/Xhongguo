package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.SurfaceAllowlist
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
    const val RESPONSE_ROUTE="native-home-pager-response"
    data class ResponseMatch(val method:String) {
        fun encode()=method
        companion object {
            fun decode(raw:String)=raw.takeIf { it.isNotBlank() && it.length<=512 && '|' !in it }?.let(::ResponseMatch)
        }
    }
    private val responseSlot=NativeContractRegistry.Key(RESPONSE_ROUTE,Method::class.java)
    fun acceptResponse(loader:ClassLoader,match:ResponseMatch):Boolean=runCatching {
        val owner=Class.forName(OWNER,false,loader)
        val model=Class.forName(RESPONSE,false,loader)
        val method=ContractResolver.verifiedDeclared(owner,match.method,Void.TYPE,arrayOf(model),false)
            ?:return@runCatching false
        NativeContractRegistry.accept(loader,responseSlot,method)
    }.getOrDefault(false)
    private val registered=mutableSetOf<Method>()
    private val responseScope=ThreadLocal<Pair<Any,Any>?>()
    private var cacheWritesProtected=false
    @Volatile private var boundResponse:Method?=null
    fun responseReady(loader:ClassLoader)=NativeContractRegistry.get(loader,responseSlot)?.let { it==boundResponse }==true
    // Hj (and older response consumers) may persist the very same argument.
    // Only restore the original response at the verified native cache boundary.
    private fun protectResponseCache(loader:ClassLoader,registrar:NativeHookRegistrar):Boolean {
        if(cacheWritesProtected)return true
        return runCatching {
            val owner=Class.forName("com.dragon.read.component.biz.impl.BookMallDataCacheMgr",false,loader)
            val response=Class.forName(RESPONSE,false,loader)
            val completable=Class.forName("io.reactivex.Completable",false,loader)
            val bottom="com.dragon.read.rpc.model.BottomTabBarItemType"
            val methods=owner.declaredMethods.filter { m->
                val args=m.parameterTypes
                Modifier.isStatic(m.modifiers) && !m.isBridge && !m.isSynthetic && args.count { it==response }==1 &&
                    ((m.returnType==completable && args.all { it==response || it==Integer.TYPE || it.name==bottom }) ||
                        (m.returnType==Void.TYPE && args.toList()==listOf(response)))
            }
            if(methods.none { it.returnType==completable } || methods.size>8)return@runCatching false
            cacheWritesProtected=methods.map { method->
                val index=method.parameterTypes.indexOf(response)
                registrar.exact(method,RESPONSE_ROUTE,"xh_home_cache_original_"+method.name) { chain->
                    val active=responseScope.get()
                    if(active==null || chain.getArg(index)!==active.first)chain.proceed()
                    else chain.proceed(chain.args.toTypedArray().also { it[index]=active.second })
                }
            }.all { it }
            cacheWritesProtected
        }.getOrDefault(false)
    }
    private data class ItemReader(val type:Class<*>,val id:Field,val title:Field)
    private data class Read(val item:ItemReader,val enumNames:Map<Int,String>)
    private data class Prepared(val value:Any,val plan:HomeTopTabPolicy.Plan)
    @Volatile private var settings: () -> Map<String, *> = { emptyMap<String, Any>() }
    private val plans=WeakIdentityStore<Any,HomeTopTabPolicy.Plan>()
    private var cachePlan:Pair<Long,HomeTopTabPolicy.Plan>?=null
    private val mainHandler=android.os.Handler(Looper.getMainLooper())
    private val labelsById=linkedMapOf<Int,String>()
    private val observedIds=linkedSetOf<Int>()
    private val reportedCategories=linkedSetOf<String>()
    private val discoveryWorker=java.util.concurrent.Executors.newSingleThreadExecutor { task->
        Thread(task,"xh-home-category-discovery").apply { isDaemon=true }
    }
    private fun discoverCategories(fragment:Any,tabs:List<HomeTopTabPolicy.Tab>) {
        val ctx=(runCatching { fragment.javaClass.getMethod("getActivity").invoke(fragment) as? Activity }.getOrNull()
            ?:return).applicationContext
        val policy=com.yagay.xhongguo.HomeCategoryPolicy
        val proposed=policy.newKeys(tabs.mapNotNull { policy.candidate(it.enumName,it.label) },settings().keys+reportedCategories)
        if(proposed.isEmpty())return
        reportedCategories.addAll(proposed)
        discoveryWorker.execute {
            val ok=runCatching {
                ctx.contentResolver.call(com.yagay.xhongguo.ModuleSettingsStore.URI,"home_category_discovery",null,
                    android.os.Bundle().apply { putStringArrayList("keys",ArrayList(proposed)) })?.getBoolean("ok")==true
            }.getOrDefault(false)
            if(!ok)mainHandler.post { reportedCategories.removeAll(proposed.toSet()) }
        }
    }
    private val observedFragments=WeakIdentityStore<Any,Boolean>()
    private val pendingVerify=WeakIdentityStore<Any,Boolean>()
    private val diagnostics=WeakIdentityStore<Any,String>()
    private val adapterOwners=WeakIdentityStore<Any,WeakReference<Any>>()
    private val sourceDiagnostics=linkedMapOf<String,String>()
    private fun sourcePlan(source:String,tabs:List<HomeTopTabPolicy.Tab>,index:Int):HomeTopTabPolicy.Plan? {
        val (allow,enabled)=selected()
        val plan=HomeTopTabPolicy.plan(tabs,index,enabled,allow)
        val detail="ids="+tabs.map { it.id }+" enums="+tabs.map { it.enumName }+" titles="+tabs.map { it.label }+
            " allowlist="+allow+" enabled="+enabled+" removed="+plan?.removedIds.orEmpty()
        if(sourceDiagnostics.put(source,detail)!=detail)LogUtil.info("首页分页数据 "+source+": "+detail)
        return plan
    }
    private var installedRead:Read?=null
    private var installedRegistrar:NativeHookRegistrar?=null
    private var enabledRevision:Pair<Boolean,Set<String>>?=null
    private fun field(c:Class<*>,name:String,type:Class<*>)=c.getDeclaredField(name).apply {
        require(this.type==type && !Modifier.isStatic(modifiers));isAccessible=true
    }
    private fun concrete(m:Method)=!Modifier.isAbstract(m.modifiers) && !Modifier.isStatic(m.modifiers) && !m.isBridge && !m.isSynthetic
    private fun selected():Pair<Boolean,Set<String>> {
        val p=RuntimeSettingsValues(settings())
        if(!p.getBoolean("master_on"))return false to emptySet()
        val allow=p.getBoolean(SurfaceAllowlist.Region.TOP.mode,false)
        if(!allow && !p.getBoolean(PlayerControlPolicy.MASTER))return false to emptySet()
        val discovered=p.keys.map(SurfaceAllowlist::legacy).filter(com.yagay.xhongguo.HomeCategoryPolicy::isDynamic)
        return allow to (HomeTopTabPolicy.keys+discovered)
            .filterTo(linkedSetOf()) { p.getBoolean(if(allow)SurfaceAllowlist.key(it) else it,false) }
    }
    private fun tab(r:Read,id:Int,title:String?)=HomeTopTabPolicy.Tab(id,title ?: labelsById[id],r.enumNames[id])
    private fun readItems(r:Read,list:List<*>):List<HomeTopTabPolicy.Tab>? {
        if(list.any { it==null || it.javaClass!=r.item.type })return null
        return list.map { item->tab(r,r.item.id.getInt(item),r.item.title.get(item) as? String) }
    }
    private fun remember(tabs:List<HomeTopTabPolicy.Tab>) {
        for(t in tabs) {
            if(observedIds.size<256)observedIds.add(t.id)
            if(!t.label.isNullOrBlank() && labelsById.size<256)labelsById[t.id]=t.label
        }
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
        if(!main())return false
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
        val plan=sourcePlan("cache",tabs,idx) ?: return null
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
        val plan=sourcePlan("response",tabs,index.getInt(model)) ?: return null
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
    private data class PagerPort(val field:Field,val get:Method,val set:Method)
    private data class AdapterPort(val ids:Field,val names:Field,val count:Method,val corroborated:Boolean=false)
    private data class LivePager(val adapter:Any,val port:AdapterPort,val ids:List<Int>,val names:List<String>)
    private val pagerPorts=linkedMapOf<Class<*>,List<PagerPort>>()
    private val adapterPorts=object:LinkedHashMap<Class<*>,AdapterPort>(16,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,AdapterPort>)=size>32
    }
    private val observedAdapterMethods=mutableSetOf<Method>()
    private val observedPagerMethods=mutableSetOf<Method>()
    private fun fields(type:Class<*>)=generateSequence<Class<*>>(type) { it.superclass }
        .flatMap { it.declaredFields.asSequence() }.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }.toList()
    private fun ports(owner:Class<*>):List<PagerPort> {
        pagerPorts[owner]?.let { return it }
        val found=fields(owner).mapNotNull { f->
            runCatching {
                if(!android.view.View::class.java.isAssignableFrom(f.type))return@runCatching null
                val get=f.type.getMethod("getAdapter")
                val current=f.type.getMethod("getCurrentItem")
                val set=f.type.getMethod("setAdapter",get.returnType)
                if(get.returnType.isPrimitive || current.returnType!=Integer.TYPE || set.returnType!=Void.TYPE ||
                    f.type.methods.none { it.name=="setCurrentItem" && it.parameterCount in 1..2 &&
                        it.parameterTypes.firstOrNull()==Integer.TYPE })return@runCatching null
                f.isAccessible=true
                PagerPort(f,get,set)
            }.getOrNull()
        }
        if(found.isNotEmpty())pagerPorts[owner]=found
        return found
    }
    private fun nativeOwner(fragment:Any,adapter:Any):Boolean =
        fields(fragment.javaClass).any { f->
            f.type.isInstance(adapter) && f.type!=Any::class.java &&
                runCatching { f.isAccessible=true;f.get(fragment)===adapter }.getOrDefault(false)
        } || fields(adapter.javaClass).any { f->
            f.type.isInstance(fragment) && f.type!=Any::class.java &&
                runCatching { f.isAccessible=true;f.get(adapter)===fragment }.getOrDefault(false)
        }
    private fun readLive(adapter:Any,p:AdapterPort,r:Read):LivePager? = runCatching {
        val count=p.count.invoke(adapter) as? Int ?:return@runCatching null
        val ids=p.ids.get(adapter) as? List<*> ?:return@runCatching null
        val names=p.names.get(adapter) as? List<*> ?:return@runCatching null
        if(count !in 1..100 || ids.size!=count || names.size!=count ||
            ids.any { it !is Int } || names.any { it !is String })return@runCatching null
        val integers=ids.filterIsInstance<Int>()
        if(integers.distinct().size!=count || integers.none { it in r.enumNames || it in observedIds })
            return@runCatching null
        val titles=names.filterIsInstance<String>()
        if(p.corroborated && (integers.any { it !in observedIds } ||
            integers.zip(titles).any { (id,title)->labelsById[id]!=title }))return@runCatching null
        LivePager(adapter,p,integers,titles)
    }.getOrNull()
    private fun genericElement(field:Field)=runCatching {
        (field.genericType as? ParameterizedType)?.actualTypeArguments?.singleOrNull()
    }.getOrNull()
    private fun discoverAdapter(adapter:Any,r:Read):LivePager? {
        val type=adapter.javaClass
        adapterPorts[type]?.let { cached->
            readLive(adapter,cached,r)?.let { return it }
            adapterPorts.remove(type)
        }
        val count=runCatching { type.getMethod("getCount") }.getOrNull() ?:return null
        if(count.returnType!=Integer.TYPE)return null
        val lists=fields(type).filter { List::class.java.isAssignableFrom(it.type) }.onEach { it.isAccessible=true }
        val typedIds=lists.filter { genericElement(it)==java.lang.Integer::class.java }
        val typedNames=lists.filter { genericElement(it)==String::class.java }
        val exact=typedIds.flatMap { ids->typedNames.mapNotNull { names->readLive(adapter,AdapterPort(ids,names,count),r) } }
        // Erased signatures require corroboration with the actual native data
        // previously seen at the model boundary, never title-based filtering.
        val live=if(exact.isNotEmpty())exact.singleOrNull() else lists.flatMap { ids->
            lists.filter { it!==ids }.mapNotNull { names->
                if(genericElement(ids)!=null && genericElement(ids)!=java.lang.Integer::class.java)return@mapNotNull null
                if(genericElement(names)!=null && genericElement(names)!=String::class.java)return@mapNotNull null
                readLive(adapter,AdapterPort(ids,names,count,corroborated=true),r)
            }
        }.singleOrNull()
        if(live==null)return null
        adapterPorts[type]=live.port
        LogUtil.info("首页实际分页动态合同: adapter="+type.name+" ids="+live.port.ids.name+" names="+live.port.names.name)
        return live
    }
    private fun livePager(fragment:Any,r:Read):LivePager? =
        ports(fragment.javaClass).mapNotNull { p->
            runCatching {
                val pager=p.field.get(fragment) ?:return@runCatching null
                val adapter=p.get.invoke(pager) ?:return@runCatching null
                if(!nativeOwner(fragment,adapter))return@runCatching null
                discoverAdapter(adapter,r)
            }.getOrNull()
        }.singleOrNull()
    private fun watchAdapter(fragment:Any,adapter:Any,r:Read) {
        adapterOwners[adapter]=WeakReference(fragment)
        adapterOwners.trimOldest(16)
        val registrar=installedRegistrar ?:return
        val notify=runCatching { adapter.javaClass.getMethod("notifyDataSetChanged") }.getOrNull() ?:return
        if(notify in observedAdapterMethods)return
        if(registrar.exact(notify,ROUTE,"xh_home_pager_observed_notify") { chain->
            val result=chain.proceed()
            if(main())FeatureFaultGuard.run(ROUTE) {
                val supplied=chain.thisObject ?:return@run
                val fragment=adapterOwners[supplied]?.get() ?:return@run
                if(home(fragment))scheduleVerify(fragment,r)
            }
            result
        })observedAdapterMethods.add(notify)
    }
    private fun observe(fragment:Any,r:Read) {
        if(!home(fragment))return
        observedFragments[fragment]=true
        observedFragments.trimOldest(8)
        scheduleVerify(fragment,r)
    }
    private fun installPagerEvidence(registrar:NativeHookRegistrar,owner:Class<*>,r:Read) {
        fun registerPorts() {
            for(p in ports(owner))if(p.set !in observedPagerMethods) {
                if(registrar.exact(p.set,ROUTE,"xh_home_pager_observed_adapter") { chain->
                    val result=chain.proceed()
                    if(main())FeatureFaultGuard.run(ROUTE) {
                        val target=chain.thisObject ?:return@run
                        val supplied=chain.getArg(0) ?:return@run
                        val fragment=fields(supplied.javaClass).filter { owner.isAssignableFrom(it.type) }
                            .mapNotNull { f->runCatching { f.isAccessible=true;f.get(supplied) }.getOrNull() }
                            .distinct().singleOrNull()
                        val candidates=(observedFragments.snapshot().map { it.first }+listOfNotNull(fragment)).distinct()
                        candidates.filter { home(it) && ports(it.javaClass).any { port->
                            runCatching { port.field.get(it)===target }.getOrDefault(false)
                        } && nativeOwner(it,supplied) }.forEach { observe(it,r);watchAdapter(it,supplied,r) }
                    }
                    result
                })observedPagerMethods.add(p.set)
            }
        }
        registerPorts()
        val events=setOf("onCreateContent","onResume","onVisible","onSeriesMallTabChange","onPerformTabChanged","onConfigurationChanged")
        owner.declaredMethods.filter { concrete(it) && it.name in events }.forEach { method->
            registrar.exact(method,ROUTE,"xh_home_pager_lifecycle_"+method.name) { chain->
                val result=chain.proceed()
                if(main())FeatureFaultGuard.run(ROUTE) {
                    registerPorts()
                    chain.thisObject?.let { observe(it,r) }
                }
                result
            }
        }
        owner.declaredMethods.singleOrNull { concrete(it) && it.name=="onDestroyView" && it.parameterCount==0 }?.let { method->
            registrar.exact(method,ROUTE,"xh_home_pager_retire") { chain->
                if(main())chain.thisObject?.let { fragment->
                    observedFragments.remove(fragment);pendingVerify.remove(fragment);plans.remove(fragment);diagnostics.remove(fragment)
                    adapterOwners.snapshot().filter { it.second.get()===fragment }.forEach { adapterOwners.remove(it.first) }
                }
                chain.proceed()
            }
        }
        LogUtil.info("首页实际分页动态发现: pagerFields="+ports(owner).size)
    }
    fun settingsChanged() {
        if(!main()) { mainHandler.post { settingsChanged() };return }
        val now=selected()
        if(enabledRevision==now)return
        enabledRevision=now
        val r=installedRead ?:return
        observedFragments.snapshot().forEach { (fragment,_)->scheduleVerify(fragment,r) }
    }
    private fun diagnostic(fragment:Any,message:String) {
        if(diagnostics.put(fragment,message)!=message)LogUtil.info("首页分页实际验证: "+message)
    }
    private fun scheduleVerify(fragment:Any,r:Read) {
        if(pendingVerify[fragment]==true)return
        pendingVerify[fragment]=true
        val weak=WeakReference(fragment)
        mainHandler.post {
            FeatureFaultGuard.run(ROUTE) {
                val owner=weak.get() ?:return@run
                if(pendingVerify.remove(owner)!=true || !home(owner))return@run
                val (allow,enabled)=selected()
                val live=livePager(owner,r)
                if(live==null) {
                    if(allow || enabled.isNotEmpty()) {
                        diagnostic(owner,"no unique live native pager; retry on native lifecycle/publication")
                        enabled.forEach { FeatureTrace.featureBatched(it,FeatureTrace.Stage.MISSING,"actual native pager not verified",ROUTE) }
                    }
                    return@run
                }
                watchAdapter(owner,live.adapter,r)
                val ids=live.ids;val names=live.names;val count=ids.size
                val tabs=ids.indices.map { tab(r,ids[it],names[it]) };remember(tabs)
                discoverCategories(owner,tabs)
                val pending=cachePlan
                if(pending!=null && android.os.SystemClock.uptimeMillis()-pending.first in 0L..5000L &&
                    pending.second.remainingIds==ids) {
                    if(plans[owner]==null)plans[owner]=pending.second
                    cachePlan=null
                }
                val stillPresent=tabs.filter { HomeTopTabPolicy.hides(it,enabled,allow) }.mapNotNull(HomeTopTabPolicy::key).toSet()
                val plan=plans[owner]
                val allowedLast=count==1 && tabs.all { HomeTopTabPolicy.hides(it,enabled,allow) }
                if(!allowedLast)for(key in stillPresent)
                    FeatureTrace.featureBatched(key,FeatureTrace.Stage.MISSING,"native pager still contains selected category; awaiting native publication",ROUTE)
                if(plan!=null && plan.removedIds.none { it in ids } && plan.remainingIds.all { it in ids }) {
                    for(key in plan.removedKeys.filter { (if(allow)it !in enabled else it in enabled) && it !in stillPresent })
                        FeatureTrace.featureBatched(key,FeatureTrace.Stage.APPLIED,"actual native adapter excludes category; count=$count",ROUTE)
                }
                diagnostic(owner,"count=$count ids=$ids enums="+tabs.map { it.enumName }+
                    " titles=$names remainingHidden=$stillPresent retainedLast=$allowedLast")
            }
        }
    }
    fun installDiscoveredResponse(loader:ClassLoader) {
        val r=installedRead ?:return
        val registrar=installedRegistrar ?:return
        val responseMethod=NativeContractRegistry.get(loader,responseSlot) ?:return
        if(responseMethod in registered)return
        if(!protectResponseCache(loader,registrar)) {
            FeatureTrace.route(RESPONSE_ROUTE,FeatureTrace.Stage.MISSING,"native cache write boundary unavailable")
            return
        }
        runCatching {
            val bound=registrar.exact(responseMethod,RESPONSE_ROUTE,"xh_home_pager_response") { chain ->
                val fragment=chain.thisObject
                val prepared=FeatureFaultGuard.prepare(ROUTE) {
                    if(fragment==null || !home(fragment))null
                    else {
                        observe(fragment,r)
                        chain.getArg(0)?.let { responseCopy(it,r) }
                    }
                }
                if(prepared==null)chain.proceed() else {
                    if(fragment!=null)plans[fragment]=prepared.plan
                    val previous=responseScope.get()
                    val original=chain.getArg(0)
                    if(original!=null)responseScope.set(prepared.value to original)
                    val result=try { chain.proceed(arrayOf<Any?>(prepared.value)) }
                        finally { if(previous==null)responseScope.remove() else responseScope.set(previous) }
                    if(fragment!=null)scheduleVerify(fragment,r)
                    report(prepared.plan,FeatureTrace.Stage.TRIGGERED,"native response presentation filtered")
                    result
                }
            }
            if(bound) {
                registered.add(responseMethod)
                boundResponse=responseMethod
                LogUtil.info("首页分页响应合同: "+responseMethod.toGenericString())
            }
        }.onFailure { LogUtil.warn("首页分页响应合同未匹配 "+it.javaClass.simpleName) }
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
            installedRead=r;installedRegistrar=registrar
            installDiscoveredResponse(loader)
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
            val commit=owner.declaredMethods.single { method->
                val types=method.parameterTypes
                concrete(method) && method.returnType==Void.TYPE && types.size==7 &&
                    (types[0].name==SOURCE || types[0].isEnum) &&
                    types.drop(1)==listOf(List::class.java,Integer.TYPE,String::class.java,
                        String::class.java,String::class.java,response) &&
                    ((method.genericParameterTypes[1] as? ParameterizedType)?.actualTypeArguments?.singleOrNull()
                        ?.let { it==java.lang.Integer::class.java } ?: (types[0].name==SOURCE))
            }
            registrar.exact(commit,ROUTE,"xh_home_pager_commit") { chain ->
                val fragment=chain.thisObject
                val ids=chain.getArg(1) as? List<*>
                val idx=chain.getArg(2) as? Int
                val prepared=FeatureFaultGuard.prepare(ROUTE) {
                    if(fragment==null || !home(fragment) || ids==null || idx==null || ids.any { it !is Int })return@prepare null
                    val original=chain.getArg(6)
                    observe(fragment,r)
                    val tabs=ids.map { tab(r,it as Int,null) };remember(tabs);discoverCategories(fragment,tabs)
                    val plan=sourcePlan("commit",tabs,idx) ?: return@prepare null
                    if(plan.removedIds.isEmpty()) { report(plan,FeatureTrace.Stage.BLOCKED,"commit");return@prepare null }
                    val args=chain.args.toTypedArray()
                    args[1]=ArrayList(plan.kept.map { ids[it] });args[2]=plan.selectedIndex
                    if(original!=null) {
                        val source=field(original.javaClass,"bookMallTabDataList",List::class.java).get(original) as? List<*>
                            ?:return@prepare null
                        val sourceTabs=readItems(r,source) ?:return@prepare null
                        // Native publication and response must agree; never
                        // commit a filtered ID list alongside removed response entries.
                        if(sourceTabs.any { it.id in plan.removedIds }) {
                            val filtered=responseCopy(original,r)
                            if(filtered==null || !filtered.plan.removedIds.containsAll(
                                    sourceTabs.map { it.id }.filter { it in plan.removedIds })) {
                                LogUtil.warn("首页分页提交保留原始数据: response copy could not corroborate removed IDs")
                                return@prepare null
                            }
                            args[6]=filtered.value
                        }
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
            installPagerEvidence(registrar,owner,r)
        }.onFailure { LogUtil.warn("首页分页动态合同未完整绑定 "+it.javaClass.simpleName+": "+it.message) }
    }
}
