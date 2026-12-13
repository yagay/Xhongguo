package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.OfficialSettingsCleanupPolicy
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** DEX-proven official settings list producers. Only copy the native list;
 * never hide a TextView, change row listeners, or inject a module entry. */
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
    private data class Binding(val owner:Class<*>,val builders:List<Method>,val item:Class<*>,val action:Class<*>,
        val title:Field,val callback:Field)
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
            Binding(owner,match.lists.builders.map { NativeMethodRole.concrete(owner,it,List::class.java,adapter) },
                item,action,field(match.row.titleField,CharSequence::class.java),field(match.row.actionField,action))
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
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,read:()->Map<String,*>) {
        val b=NativeContractRegistry.get(loader,key) ?:return
        expected=b.builders.size
        for(method in b.builders)if(method !in installed) {
            if(registrar.exact(method,ROUTE,"xh_official_settings_filter_"+method.name) { chain->
                val original=chain.proceed()
                val activity=chain.thisObject as? Activity
                if(activity==null || !b.owner.isInstance(activity) || activity.isFinishing || activity.isDestroyed ||
                    Looper.myLooper()!=Looper.getMainLooper() || original !is List<*> || original.size !in 1..200)
                    return@exact original
                FeatureFaultGuard.prepare(ROUTE) {
                    val prefs=read()
                    val values=RuntimeSettingsValues(prefs)
                    val policy=OfficialSettingsCleanupPolicy
                    // Each action implementation is a native identity scoped
                    // to the exact APK and producer. Reused actions in a list
                    // are ambiguous and never removed. Titles are UI metadata.
                    val observed=original.map { row->
                        if(row==null || row.javaClass!=b.item)null else runCatching {
                            val action=b.callback.get(row) ?:return@runCatching null
                            if(!b.action.isInstance(action))return@runCatching null
                            policy.record(hostFingerprint,method.name,b.item.name,action.javaClass.name,
                                b.title.get(row) as? CharSequence)
                        }.getOrNull()
                    }
                    val unique=policy.unique(observed)
                    discover(activity,unique.values.toList(),prefs)
                    val active=values.getBoolean("master_on") && values.getBoolean(policy.MASTER)
                    val selected=prefs.keys.filter { policy.isDynamic(it) && values.getBoolean(it) }.toSet()
                    val removed=if(active)policy.removed(unique,selected,original.size) else emptySet()
                    LogUtil.info("官方设置清理: producer="+method.name+" rows="+original.size+" confirmed="+unique.size+
                        " removed="+removed.size+" identities="+unique.values.joinToString())
                    if(removed.isEmpty())return@prepare null
                    val copy=ArrayList(original.filterIndexed { index,_->index !in removed })
                    for(index in removed) {
                        val identity=policy.identity(unique.getValue(index))
                        selected.filter { policy.identity(it)==identity }.forEach { setting->
                            FeatureTrace.featureBatched(setting,FeatureTrace.Stage.TRIGGERED,"native settings row removed from producer list",ROUTE)
                        }
                    }
                    FeatureTrace.featureBatched(policy.MASTER,FeatureTrace.Stage.TRIGGERED,"native settings list filtered",ROUTE)
                    copy
                } ?:original
            })installed.add(method)
        }
    }
}
