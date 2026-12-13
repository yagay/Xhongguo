package com.yagay.xhongguo.hooks

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.OfficialSettingsCleanupPolicy
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** KMP-only native settings cleanup. Intercept the ordered presentation list
 * before Compose builds groups/rows; never mutate original models, selection
 * state, native callbacks or source list. No legacy RecyclerView hooks. */
internal object NativeSettingsRows {
    const val PAGE="com.dragon.read.kmp.mine.settings.ui.KmpSettingsPageKt"
    const val ROUTE="native-official-settings-cleanup"
    data class Match(val ordered:String,val controller:String,val page:String,val pageId:String,
        val pageItems:String,val model:String,val businessId:String,val titleState:String) {
        fun encode()=listOf(ordered,controller,page,pageId,pageItems,model,businessId,titleState).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=8 || p.any { it.isBlank() || it.length>512 })return null
                return Match(p[0],p[1],p[2],p[3],p[4],p[5],p[6],p[7])
            }
        }
    }
    private data class Binding(val ordered:Method,val pageId:Method,val pageItems:Method,
        val model:Class<*>,val id:Field,val title:Field,val value:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun discovered(loader:ClassLoader)=NativeContractRegistry.get(loader,key)!=null
    @Volatile private var installed=false
    fun ready()=installed
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val b=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(PAGE);val controller=load(match.controller);val page=load(match.page)
            val model=load(match.model)
            val state=load("androidx.compose.runtime.State")
            val mutable=load("androidx.compose.runtime.MutableState")
            require(page.isInterface && state.isAssignableFrom(mutable))
            val ordered=NativeMethodRole.concrete(owner,match.ordered,List::class.java,controller,page)
            require(Modifier.isStatic(ordered.modifiers))
            val pageId=NativeMethodRole.interfaceDispatch(page,match.pageId,String::class.java)
            val pageItems=NativeMethodRole.interfaceDispatch(page,match.pageItems,List::class.java)
            require(model.getMethod("getType").returnType==Integer.TYPE)
            fun field(name:String,type:Class<*>)=model.getDeclaredField(name).apply {
                require(this.type==type && !Modifier.isStatic(modifiers));isAccessible=true
            }
            val getValue=state.getMethod("getValue").apply { require(returnType==Any::class.java) }
            Binding(ordered,pageId,pageItems,model,field(match.businessId,String::class.java),
                field(match.titleState,mutable),getValue)
        }.getOrNull() ?:return false
        return NativeContractRegistry.accept(loader,key,b)
    }
    private val worker=java.util.concurrent.Executors.newSingleThreadExecutor { task->
        Thread(task,"xh-kmp-settings-discovery").apply { isDaemon=true }
    }
    private val reported=linkedSetOf<String>()
    private var lastEvidence=""
    private fun discover(context:Context,keys:List<String>,current:Map<String,*>) {
        val policy=OfficialSettingsCleanupPolicy
        val proposed=policy.newKeys(keys,current.keys+reported)
        if(proposed.isEmpty())return
        reported.addAll(proposed)
        val app=context.applicationContext ?:context
        worker.execute {
            val ok=runCatching {
                app.contentResolver.call(ModuleSettingsStore.URI,"official_settings_discovery",null,
                    android.os.Bundle().apply { putStringArrayList("keys",ArrayList(proposed)) })?.getBoolean("ok")==true
            }.getOrDefault(false)
            if(!ok)Handler(Looper.getMainLooper()).post { reported.removeAll(proposed.toSet()) }
        }
    }
    fun install(context:Context,loader:ClassLoader,registrar:NativeHookRegistrar,read:()->Map<String,*>) {
        val b=NativeContractRegistry.get(loader,key) ?:return
        if(installed)return
        installed=registrar.exact(b.ordered,ROUTE,"xh_kmp_settings_ordered_items") { chain->
            val original=chain.proceed()
            if(Looper.myLooper()!=Looper.getMainLooper() || original !is List<*> || original.size !in 1..200)return@exact original
            FeatureFaultGuard.prepare(ROUTE) {
                val page=chain.getArg(1) ?:return@prepare null
                val pageId=b.pageId.invoke(page) as? String ?:return@prepare null
                val policy=OfficialSettingsCleanupPolicy
                // The shared KMP UI also serves reader/audio pages.
                // Restrict this feature to the official Mine settings root.
                if(!policy.supportsPage(pageId))return@prepare null
                val source=b.pageItems.invoke(page) as? List<*> ?:return@prepare null
                if(source.size !in 1..200)return@prepare null
                // Prove that each ordered item belongs to the actual page,
                // without calling model equality or changing the source list.
                val owned=java.util.IdentityHashMap<Any,Boolean>()
                source.forEach { if(it!=null)owned[it]=true }
                if(original.any { it==null || !b.model.isInstance(it) || !owned.containsKey(it) })return@prepare null
                val prefs=read()
                val values=RuntimeSettingsValues(prefs)
                val observed=original.map { model->
                    runCatching {
                        val id=b.id.get(model) as? String ?:return@runCatching null
                        val state=b.title.get(model) ?:return@runCatching null
                        val title=b.value.invoke(state) as? CharSequence
                        policy.record(pageId,id,title)
                    }.getOrNull()
                }
                val unique=policy.unique(observed)
                discover(context,unique.values.toList(),prefs)
                val active=values.getBoolean("master_on") && values.getBoolean(policy.MASTER)
                val selected=values.keys.filter { policy.isDynamic(it) && values.getBoolean(it) }.toSet()
                val removed=if(active)policy.removed(unique,selected,original.size) else emptySet()
                val evidence="page="+pageId+" ordered="+original.size+" source="+source.size+" confirmed="+unique.size+
                    " removed="+removed.size+" ids="+original.map { runCatching { b.id.get(it) }.getOrNull() }+
                    " keys="+unique.values.joinToString()
                if(evidence!=lastEvidence) {
                    lastEvidence=evidence
                    LogUtil.info("官方KMP设置清理: "+evidence)
                }
                if(removed.isEmpty())return@prepare null
                val filtered=ArrayList(original.filterIndexed { index,_->index !in removed })
                for(index in removed) {
                    val identity=policy.identity(unique.getValue(index))
                    selected.filter { policy.identity(it)==identity }.forEach { setting->
                        FeatureTrace.featureBatched(setting,FeatureTrace.Stage.APPLIED,"native KMP ordered presentation item excluded",ROUTE)
                    }
                }
                FeatureTrace.featureBatched(policy.MASTER,FeatureTrace.Stage.APPLIED,"native KMP list filtered before grouping",ROUTE)
                filtered
            } ?:original
        }
        if(installed)LogUtil.info("官方KMP设置清理合同: "+b.ordered.toGenericString()+" id="+b.id.name+" title="+b.title.name)
    }
}
