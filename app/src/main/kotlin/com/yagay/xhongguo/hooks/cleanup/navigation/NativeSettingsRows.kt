package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.OfficialSettingsCleanupPolicy
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** DEX-proven producers and native row presentation. Preserve the original
 * list, group metadata, adapter indices, listeners and observer callbacks.
 * 74732: cache-size observers call notifyItemChanged with a stored index.
 * Collapse only the entire confirmed holder and its decoration offsets. */
internal object NativeSettingsRows {
    const val ACTIVITY="com.dragon.read.component.biz.impl.mine.settings.SettingsActivity"
    const val ROUTE="native-official-settings-cleanup"
    data class ListRole(val holder:String,val adapter:String,val builders:List<String>)
    data class RowRole(val holder:String,val item:String,val action:String,val click:String,val titleField:String,val actionField:String)
    data class Match(val lists:ListRole,val row:RowRole) {
        fun encode()=(listOf(row.holder,lists.adapter,row.item,row.action,row.click,row.titleField,row.actionField)+lists.builders).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size !in 8..11 || p.any { it.isBlank() || it.length>512 })return null
                val builders=p.drop(7)
                if(builders.distinct().size!=builders.size)return null
                return Match(ListRole(p[0],p[1],builders),RowRole(p[0],p[2],p[3],p[4],p[5],p[6]))
            }
        }
    }
    fun join(lists:Collection<ListRole>,rows:Collection<RowRole>)=
        lists.flatMap { list->rows.filter { it.holder==list.holder }.map { Match(list,it) } }.distinct()
    private data class Binding(val owner:Class<*>,val builders:List<Method>,val adapter:Class<*>,
        val holder:Class<*>,val item:Class<*>,val action:Class<*>,val title:Field,val callback:Field,
        val bind:Method,val recycle:Method,val destroy:Method,val boundData:Method,val itemView:Field,
        val recycler:Field,val adapterField:Field,val offsets:Class<*>,val recyclerState:Class<*>)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    @Volatile private var hostFingerprint=""
    fun fingerprint(value:String) { hostFingerprint=value }
    fun discovered(loader:ClassLoader)=NativeContractRegistry.get(loader,key)!=null
    private val installed=linkedSetOf<Method>()
    private var expected=0
    fun ready()=expected>0 && installed.size==expected
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val b=runCatching {
            require(Match.decode(match.encode())==match && match.lists.holder==match.row.holder)
            fun load(n:String)=Class.forName(n,false,loader)
            val owner=load(ACTIVITY);val adapter=load(match.lists.adapter);val holder=load(match.row.holder)
            val holderBase=load("com.dragon.read.recyler.AbsRecyclerViewHolder")
            require(Activity::class.java.isAssignableFrom(owner) && holderBase.isAssignableFrom(holder))
            val item=load(match.row.item);val action=load(match.row.action)
            require(!Modifier.isAbstract(item.modifiers) && action.isInterface)
            val click=NativeMethodRole.interfaceDispatch(action,match.row.click,Void.TYPE,View::class.java,item,Integer.TYPE)
            require(action.methods.filter { Modifier.isAbstract(it.modifiers) }==listOf(click))
            item.getDeclaredConstructor(CharSequence::class.java,action)
            fun field(name:String,type:Class<*>)=item.getDeclaredField(name).apply {
                require(this.type==type && !Modifier.isStatic(modifiers));isAccessible=true
            }
            val recycler=load("androidx.recyclerview.widget.RecyclerView")
            val viewHolder=load("androidx.recyclerview.widget.RecyclerView\$ViewHolder")
            require(load("androidx.recyclerview.widget.RecyclerView\$Adapter").isAssignableFrom(adapter))
            NativeMethodRole.concrete(holder,"onBind",Void.TYPE,Any::class.java,Integer.TYPE)
            val bind=NativeMethodRole.concrete(adapter,"onBindViewHolder",Void.TYPE,holderBase,Integer.TYPE)
            val recycle=NativeMethodRole.concrete(adapter,"onViewRecycled",Void.TYPE,viewHolder)
            val destroy=NativeMethodRole.concrete(owner,"onDestroy",Void.TYPE)
            val bound=holderBase.getMethod("getBoundData").apply { require(returnType==Any::class.java) }
            val itemView=viewHolder.getField("itemView").apply { require(type==View::class.java) }
            fun ownerField(type:Class<*>)=owner.declaredFields.single {
                !Modifier.isStatic(it.modifiers) && type.isAssignableFrom(it.type)
            }.apply { isAccessible=true }
            Binding(owner,match.lists.builders.map { NativeMethodRole.concrete(owner,it,List::class.java,adapter) },
                adapter,holder,item,action,field(match.row.titleField,CharSequence::class.java),field(match.row.actionField,action),
                bind,recycle,destroy,bound,itemView,ownerField(recycler),ownerField(adapter),
                load("androidx.recyclerview.widget.RecyclerView\$ItemDecoration"),load("androidx.recyclerview.widget.RecyclerView\$State"))
        }.getOrNull() ?:return false
        return NativeContractRegistry.accept(loader,key,b)
    }
    private val worker=java.util.concurrent.Executors.newSingleThreadExecutor { task->
        Thread(task,"xh-official-settings-discovery").apply { isDaemon=true }
    }
    private val reported=linkedSetOf<String>()
    private fun discover(activity:Activity,keys:List<String>,current:Map<String,*>) {
        val policy=OfficialSettingsCleanupPolicy
        val proposed=policy.newKeys(keys,current.keys+reported)
        if(proposed.isEmpty())return
        reported.addAll(proposed)
        val app=activity.applicationContext
        worker.execute {
            val ok=runCatching {
                app.contentResolver.call(ModuleSettingsStore.URI,"official_settings_discovery",null,
                    android.os.Bundle().apply { putStringArrayList("keys",ArrayList(proposed)) })?.getBoolean("ok")==true
            }.getOrDefault(false)
            if(!ok)android.os.Handler(Looper.getMainLooper()).post { reported.removeAll(proposed.toSet()) }
        }
    }
    private data class Row(val model:WeakReference<Any>,val key:String)
    private data class Session(val owner:WeakReference<Activity>,val recycler:WeakReference<View>,
        val rows:Map<Int,Row>,val size:Int)
    private val sessions=WeakIdentityStore<Any,Session>()
    private data class Size(val height:Int,val top:Int?,val bottom:Int?)
    private data class Collapsed(val owner:WeakReference<Activity>,val recycler:WeakReference<View>,
        val minimumHeight:Int,val accessibility:Int)
    private val layouts=ViewLayoutLeaseStore<Size>(ViewLayoutMutation::scheduleRestore)
    private val collapsed=WeakIdentityStore<View,Collapsed>()
    private val visibility=UiVisibilityOwner(ROUTE)
    private val holders=WeakIdentityStore<Any,WeakReference<View>>()
    private val decorations=WeakIdentityStore<Any,WeakReference<View>>()
    private val decorationMethods=linkedSetOf<Method>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    private fun size(params:ViewGroup.LayoutParams)=Size(params.height,
        (params as? ViewGroup.MarginLayoutParams)?.topMargin,(params as? ViewGroup.MarginLayoutParams)?.bottomMargin)
    private fun restore(view:View) {
        val state=collapsed[view] ?:return
        layouts.restore(view) { lease->
            val params=view.layoutParams
            if(params!=null && lease.matches(params)) {
                val now=size(params)
                val old=lease.original;val applied=lease.applied
                ViewLayoutMutation.heightMargins(view,params,
                    if(now.height==applied.height)old.height else now.height,
                    if(now.top==applied.top)old.top else now.top,
                    if(now.bottom==applied.bottom)old.bottom else now.bottom)
            }
        }
        if(view.minimumHeight==0)view.minimumHeight=state.minimumHeight
        if(view.importantForAccessibility==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS)
            view.importantForAccessibility=state.accessibility
        visibility.restore(view)
        collapsed.remove(view)
    }
    private fun collapse(view:View,session:Session):Boolean {
        val owner=session.owner.get() ?:return false
        val recycler=session.recycler.get() ?:return false
        val params=view.layoutParams ?:return false
        val old=size(params)
        val zero=Size(0,old.top?.let { 0 },old.bottom?.let { 0 })
        layouts[view]=LayoutLease(params,old,zero)
        collapsed[view]=Collapsed(WeakReference(owner),WeakReference(recycler),view.minimumHeight,view.importantForAccessibility)
        return try {
            view.minimumHeight=0
            view.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            ViewLayoutMutation.heightMargins(view,params,0,zero.top,zero.bottom)
            visibility.hide(view)
            view.visibility==View.GONE && view.layoutParams?.height==0
        } catch(e:Throwable) {
            runCatching { restore(view) }
            throw e
        }
    }
    /** 74732's actual SettingsActivity has a native ItemDecoration. Discover
     * the live instance rather than hardcoding its obfuscated nested class. */
    private fun installOffsets(b:Binding,recycler:View,registrar:NativeHookRegistrar) {
        val count=recycler.javaClass.getMethod("getItemDecorationCount").invoke(recycler) as? Int ?:return
        if(count !in 0..12)return
        val get=recycler.javaClass.getMethod("getItemDecorationAt",Integer.TYPE)
        for(index in 0 until count) {
            val decoration=get.invoke(recycler,index) ?:continue
            if(!b.offsets.isInstance(decoration))continue
            val method=runCatching { decoration.javaClass.getMethod("getItemOffsets",
                Rect::class.java,View::class.java,b.recycler.type,b.recyclerState) }.getOrNull() ?:continue
            if(method.declaringClass==b.offsets || Modifier.isAbstract(method.modifiers))continue
            decorations[decoration]=WeakReference(recycler)
            if(method in decorationMethods)continue
            if(registrar.exact(method,ROUTE,"xh_official_settings_offsets_"+method.declaringClass.name) { chain->
                val result=chain.proceed()
                if(main())FeatureFaultGuard.run(ROUTE) {
                    val parent=chain.getArg(2) as? View ?:return@run
                    val view=chain.getArg(1) as? View ?:return@run
                    if(decorations[chain.thisObject]?.get()===parent && collapsed[view]?.recycler?.get()===parent)
                        (chain.getArg(0) as? Rect)?.setEmpty()
                }
                result
            })decorationMethods.add(method)
        }
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,read:()->Map<String,*>) {
        val b=NativeContractRegistry.get(loader,key) ?:return
        expected=b.builders.size+3
        for(method in b.builders)if(method !in installed) {
            if(registrar.exact(method,ROUTE,"xh_official_settings_discover_"+method.name) { chain->
                val original=chain.proceed()
                val activity=chain.thisObject as? Activity
                val adapter=chain.getArg(0)
                if(activity==null || !b.owner.isInstance(activity) || activity.isFinishing || activity.isDestroyed ||
                    !main() || adapter==null || !b.adapter.isInstance(adapter) ||
                    original !is List<*> || original.size !in 1..200)return@exact original
                FeatureFaultGuard.run(ROUTE) {
                    if(b.adapterField.get(activity)!==adapter)return@run
                    val recycler=b.recycler.get(activity) as? View ?:return@run
                    val prefs=read()
                    val policy=OfficialSettingsCleanupPolicy
                    val observed=original.map { row->
                        if(row==null || !b.item.isInstance(row))null else runCatching {
                            val action=b.callback.get(row)
                            if(action!=null && !b.action.isInstance(action))return@runCatching null
                            policy.nativeRecord(hostFingerprint,b.item.name,row.javaClass.name,action?.javaClass?.name,
                                b.title.get(row) as? CharSequence)
                        }.getOrNull()
                    }
                    val unique=policy.unique(observed)
                    val rows=unique.mapValues { (index,setting)->Row(WeakReference(original[index]!!),setting) }
                    sessions[adapter]=Session(WeakReference(activity),WeakReference(recycler),rows,original.size)
                    discover(activity,unique.values.toList(),prefs)
                    // Preserve every original row and its index. Hook only
                    // the actual owning adapter's presentation and offsets.
                    runCatching { installOffsets(b,recycler,registrar) }.onFailure {
                        LogUtil.warn("官方设置装饰合同待确认: "+it.javaClass.simpleName)
                    }
                    LogUtil.info("官方设置清理原生列表: producer="+method.name+" rows="+original.size+
                        " confirmed="+unique.size+" model="+b.item.name+" holder="+b.holder.name+
                        " nativeIndexPreserved=true identities="+unique.values.joinToString())
                }
                original
            })installed.add(method)
        }
        if(b.bind !in installed && registrar.exact(b.bind,ROUTE,"xh_official_settings_native_bind") { chain->
            val holder=chain.getArg(0)
            val adapter=chain.thisObject
            val session=if(main())sessions[adapter] else null
            // Restore a recycled holder before the host binds its next row.
            if(main() && holder!=null)holders.remove(holder)?.get()?.let { view->
                FeatureFaultGuard.run(ROUTE) { restore(view) }
            }
            val result=chain.proceed()
            if(session!=null && holder!=null && b.holder.isInstance(holder))FeatureFaultGuard.run(ROUTE) {
                val owner=session.owner.get() ?:return@run
                if(owner.isDestroyed || owner.isFinishing || b.adapterField.get(owner)!==adapter)return@run
                val position=chain.getArg(1) as? Int ?:return@run
                val row=session.rows[position] ?:return@run
                val model=row.model.get() ?:return@run
                if(b.boundData.invoke(holder)!==model)return@run
                val view=b.itemView.get(holder) as? View ?:return@run
                val values=RuntimeSettingsValues(read())
                val policy=OfficialSettingsCleanupPolicy
                if(!values.getBoolean("master_on") || !values.getBoolean(policy.MASTER))return@run
                val selected=values.keys.filter { policy.isDynamic(it) && values.getBoolean(it) }.toSet()
                val records=session.rows.mapValues { it.value.key }
                if(position !in policy.removed(records,selected,session.size))return@run
                val setting=selected.singleOrNull { policy.identity(it)==policy.identity(row.key) } ?:return@run
                if(collapse(view,session)) {
                    holders[holder]=WeakReference(view)
                    FeatureTrace.featureBatched(setting,FeatureTrace.Stage.APPLIED,"native holder GONE and height=0; adapter indices unchanged",ROUTE)
                    FeatureTrace.featureBatched(policy.MASTER,FeatureTrace.Stage.APPLIED,"native holder collapsed; adapter indices unchanged",ROUTE)
                } else {
                    restore(view)
                    FeatureTrace.featureBatched(setting,FeatureTrace.Stage.MISSING,"native holder layout not confirmed",ROUTE)
                }
            }
            result
        })installed.add(b.bind)
        if(b.recycle !in installed && registrar.exact(b.recycle,ROUTE,"xh_official_settings_native_recycle") { chain->
            if(main())chain.getArg(0)?.let { holder->holders.remove(holder)?.get()?.let { view->
                FeatureFaultGuard.run(ROUTE) { restore(view) }
            } }
            chain.proceed()
        })installed.add(b.recycle)
        if(b.destroy !in installed && registrar.exact(b.destroy,ROUTE,"xh_official_settings_retire") { chain->
            if(main())FeatureFaultGuard.run(ROUTE) {
                val owner=chain.thisObject ?:return@run
                sessions.snapshot().filter { it.second.owner.get()===owner }.forEach { sessions.remove(it.first) }
                collapsed.snapshot().filter { it.second.owner.get()===owner }.forEach { restore(it.first) }
                decorations.snapshot().filter { it.second.get()==null || it.second.get()===b.recycler.get(owner) }
                    .forEach { decorations.remove(it.first) }
            }
            chain.proceed()
        })installed.add(b.destroy)
    }
}
