package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.MineMenuPolicy
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier

/**
 * CN 7.4.2.32 (74232) DEX-verified presentation contracts.
 * Return a new list; never change server models, account status, or cached source lists.
 * No guessed obfuscated mapping on other APK versions.
 */
internal object NativeMineMenu {
    private val shortcuts get()=MineUiCleaner.selection.shortcuts
    private val drawer get()=MineUiCleaner.selection.drawer
    @Volatile var drawerBound = false
        private set
    @Volatile var shortcutsBound = false
        private set
    fun drawerReady(loader:ClassLoader)=drawerBound &&
        (SidebarModelContract.current(loader)!=null || SidebarModelContract.auditedFallback(loader)!=null)
    @Volatile private var context: android.content.Context? = null
    private val discoveryWorker=java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task,"xh-mine-discovery").apply { isDaemon=true }
    }
    private val reportedLabels=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val reportedShortcuts=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun discoveryPrefs(ctx:android.content.Context)=ctx.getSharedPreferences(
        com.yagay.xhongguo.ModuleIdentity.PREF_FILE+"_menu_discovery",android.content.Context.MODE_PRIVATE)
    internal fun discover(labels:Set<String>)=discoverLabels(labels,true)
    private fun discoverShortcuts(labels:Set<String>)=discoverLabels(labels,false)
    private fun discoverLabels(labels:Set<String>,drawerMode:Boolean) {
        val ctx=context ?: return
        val reported=if(drawerMode)reportedLabels else reportedShortcuts
        val fresh=labels.filter {
            if(drawerMode)MineMenuPolicy.isDynamicKey(MineMenuPolicy.dynamicKey(it))
            else MineMenuPolicy.isShortcutKey(MineMenuPolicy.shortcutKey(it))
        }.filter { reported.add(it) }
        if(fresh.isEmpty())return
        discoveryWorker.execute {
            val key=if(drawerMode)"drawer" else "shortcuts"
            val limit=if(drawerMode)500 else 100
            val ok=runCatching {
                val cache=discoveryPrefs(ctx)
                val existing=cache.getStringSet(key,emptySet()).orEmpty()
                val merged=(existing+fresh).take(limit).toSet()
                cache.edit().putStringSet(key,merged).commit()
            }.getOrDefault(false)
            if(!ok)reported.removeAll(fresh.toSet())
            else LogUtil.info("我的页面精简: 本地记录新菜单 count="+fresh.size)
        }
    }
    /** New labels are metadata, not configuration. Export only on explicit
     * settings/dashboard access; normal navigation never starts module IPC. */
    fun flushDiscovered() {
        val ctx=context ?: return
        discoveryWorker.execute {
            val cache=discoveryPrefs(ctx)
            for((key,method) in listOf("drawer" to "mine_drawer_discovery","shortcuts" to "mine_shortcut_discovery")) {
                val labels=cache.getStringSet(key,emptySet()).orEmpty().toList()
                val remaining=labels.filter { label->
                    val setting=if(key=="drawer")MineMenuPolicy.dynamicKey(label) else MineMenuPolicy.shortcutKey(label)
                    !com.yagay.xhongguo.ModuleSettingsStore.prefs(ctx).contains(setting)
                }
                val confirmed=labels.toSet()-remaining.toSet()
                var sent=confirmed
                for(batch in remaining.chunked(if(key=="drawer")200 else 100)) {
                    val ok=runCatching {
                        ctx.contentResolver.call(com.yagay.xhongguo.ModuleSettingsStore.URI,method,null,
                            android.os.Bundle().apply { putStringArrayList("labels",ArrayList(batch)) })?.getBoolean("ok")==true
                    }.getOrDefault(false)
                    if(ok)sent=sent+batch
                }
                if(sent.isNotEmpty())cache.edit().putStringSet(key,labels.toSet()-sent).commit()
            }
        }
    }
    fun bindContext(ctx: android.content.Context) {
        context = ctx
    }
    private const val ROUTE="mine-native-drawer"
    private const val SIDEBAR="com.dragon.read.kmp.mine.sidebar."
    private const val CONTROLLER=SIDEBAR+"MineSidebarController"
    @Volatile private var ownerNames:Set<String>?=null
    @Volatile private var presentationInstalled=false
    private val registered=linkedSetOf<java.lang.reflect.Executable>()
    private val signatures=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var lastSelection:Set<String>?=null

    fun reportSelection(selected:Set<String>) {
        synchronized(this) {
            if(lastSelection==selected)return
            lastSelection=selected.toSet()
        }
        LogUtil.info("我的右侧菜单: 已读取隐藏配置 count="+selected.size+" labels="+selected.sorted())
        selected.forEach { label->MineMenuPolicy.drawerKeys(label).forEach {
            FeatureTrace.feature(it,Stage.CONFIG,"sidebar selected",ROUTE)
        } }
    }
    private fun once(signature:String,message:()->String) {
        if(signatures.size<256 && signatures.add(signature))LogUtil.info(message())
    }
    private fun ids(loader:ClassLoader):Map<Int,String> = runCatching {
        val enumType=Class.forName("com.dragon.read.rpc.model.MyTabCellType",false,loader)
        val getValue=enumType.getMethod("getValue")
        require(enumType.isEnum && getValue.returnType==Integer.TYPE)
        val known=mapOf("CreationCenter" to "创作者中心","CreatorCenter" to "创作者中心",
            "DouyinWallet" to "我的钱包","MemberCenter" to "会员中心",
            "GameCenter" to "游戏中心","HongmanGameCenter" to "游戏中心")
        enumType.enumConstants.orEmpty().mapNotNull { value->
            val label=known[(value as? Enum<*>)?.name] ?: return@mapNotNull null
            (getValue.invoke(value) as? Int)?.let { it to label }
        }.toMap()
    }.getOrDefault(emptyMap())

    /** No mutation of server lists, unrelated objects or final capture fields.
     * Mixed lists are filtered item by item, and unknown rows stay in order. */
    private fun filter(source:List<*>,loader:ClassLoader,knownIds:Map<Int,String>,origin:String):List<*> {
        if(source.isEmpty())return source
        val binding=SidebarModelContract.current(loader) ?: SidebarModelContract.auditedFallback(loader)
        if(binding==null) {
            once("no-binding:"+origin) { "我的右侧菜单: 列表已触发但模型合同不可用 route="+origin }
            return source
        }
        val selected=drawer
        var matched=0
        val observed=linkedSetOf<String>()
        val filtered=NativeMenuFilter.filter(source,{ item->
            if(item==null || item.javaClass!=binding.model)null else {
                matched++
                runCatching {
                    MineMenuPolicy.identifiedDrawerLabel(knownIds[binding.id.get(item) as? Int],
                        binding.title.get(item) as? String)
                }.getOrNull()
            }
        },{ it in selected }) { _,label->observed.add(label) }
        if(matched==0) {
            val types=source.asSequence().take(12).map { it?.javaClass?.name ?: "null" }.distinct().toList()
            once("unmatched:"+origin+":"+types) { "我的右侧菜单: 保留未匹配列表 route="+origin+" size="+source.size+" types="+types }
            return source
        }
        discover(observed)
        val signature=origin+":"+source.size+":"+observed.sorted()+":"+filtered.removed.sorted()
        once(signature) {
            "我的右侧菜单: route="+origin+" matched="+matched+" unknown="+(source.size-matched)+
                " observed="+observed+" selected="+selected.sorted()+" removed="+filtered.removed+
                " size="+source.size+"->"+filtered.items.size
        }
        if(filtered.removed.isNotEmpty()) {
            FeatureTrace.route(ROUTE,Stage.APPLIED,origin)
            filtered.removed.distinct().forEach { label->MineMenuPolicy.drawerKeys(label).forEach {
                FeatureTrace.featureBatched(it,Stage.APPLIED,"sidebar list filtered",ROUTE)
            } }
            LogUtil.incr("mineNativeDrawerFiltered")
        }
        return filtered.items
    }

    /** DEX inventory supplies class names only. Reflection validates live members.
     * Restrict arguments to Compose/lambda presentation boundaries; never hook
     * a global List method or a model serializer. */
    fun acceptPresentationOwners(loader:ClassLoader,names:Set<String>):Boolean {
        if(names.size>96 || names.any { !it.startsWith(SIDEBAR) || it.length>512 })return false
        val valid=names.all { runCatching { Class.forName(it,false,loader) }.isSuccess }
        if(valid)ownerNames=names.toSet()
        return valid
    }
    fun presentationReady()=presentationInstalled
    private fun lambda(type:Class<*>):Boolean {
        var current:Class<*>?=type
        while(current!=null) {
            if(current.name=="kotlin.jvm.internal.Lambda" ||
                current.interfaces.any { it.name.startsWith("kotlin.jvm.functions.Function") })return true
            current=current.superclass
        }
        return false
    }
    private fun compose(member:java.lang.reflect.Executable)=member.parameterTypes.any {
        it.name.startsWith("androidx.compose.runtime.")
    }
    private fun output(member:java.lang.reflect.Method)=member.returnType==List::class.java &&
        !Modifier.isAbstract(member.modifiers) && !member.isBridge
    private fun input(member:java.lang.reflect.Executable)=member.parameterTypes.any { it==List::class.java } &&
        (compose(member) || lambda(member.declaringClass))

    @Synchronized private fun bind(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,
                                   member:java.lang.reflect.Executable,knownIds:Map<Int,String>):Boolean {
        if(member in registered)return true
        val reads=member is java.lang.reflect.Method && output(member)
        val writes=input(member)
        if(!reads && !writes)return false
        val origin=member.declaringClass.name+"#"+member.name+member.parameterTypes.joinToString(",","(",")") { it.simpleName }
        val bound=audit.attempt(ROUTE,member.toGenericString()) {
            member.isAccessible=true
            val trigger=FeatureTrace.counter(ROUTE,Stage.TRIGGERED,origin)
            NativeHookRegistrar.install(module,member,"xh_sidebar_"+origin,Hooker { chain->
                trigger.incrementAndGet()
                val replacement=if(writes)FeatureFaultGuard.prepare("mine-sidebar-arguments") {
                    val args=chain.args.toTypedArray()
                    var changed=false
                    member.parameterTypes.forEachIndexed { i,type->
                        if(type==List::class.java && i<args.size) {
                            val source=args[i] as? List<*> ?: return@forEachIndexed
                            val result=filter(source,loader,knownIds,origin+":argument"+i)
                            if(result!==source) { args[i]=result;changed=true }
                        }
                    }
                    if(changed)args else null
                } else null
                val original=NativeHookRegistrar.proceed(chain,replacement)
                if(reads && original is List<*>)FeatureFaultGuard.prepare("mine-sidebar-result") {
                    filter(original,loader,knownIds,origin+":return")
                } ?: original else original
            })
        }
        if(bound)registered.add(member)
        return bound
    }

    @Synchronized fun install(module:MainHook,loader:ClassLoader,pkg:String,audit:HookBindingAudit) {
        if(pkg!=TargetNames.CN_PACKAGE)return
        val controller=runCatching { Class.forName(CONTROLLER,false,loader) }.getOrNull() ?: return
        val knownIds=ids(loader)
        val methods=controller.declaredMethods.filter { output(it) && !Modifier.isStatic(it.modifiers) &&
            (it.parameterCount==0 || compose(it)) }
        for(method in methods)if(bind(module,loader,audit,method,knownIds))drawerBound=true
        once("controller:"+methods.size) { "我的右侧菜单: controller list routes="+methods.size+" registered="+drawerBound }
    }

    @Synchronized fun installDiscovered(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val names=ownerNames ?: return
        val knownIds=ids(loader)
        val members=names.sorted().flatMap { name->
            val type=Class.forName(name,false,loader)
            val methods=type.declaredMethods.filter {
                !Modifier.isAbstract(it.modifiers) && !it.isBridge &&
                    ((output(it) && (it.parameterCount==0 || compose(it) || lambda(type))) || input(it))
            }
            methods+type.declaredConstructors.filter(::input)
        }.distinct()
        if(members.size>128) {
            FeatureTrace.route(ROUTE,Stage.MISSING,"sidebar presentation candidate limit")
            LogUtil.warn("我的右侧菜单: 展示候选超限，保留原列表")
            return
        }
        var count=0
        for(member in members)if(bind(module,loader,audit,member,knownIds))count++
        if(count>0)drawerBound=true
        // A completed empty inventory is not applied evidence. It is only
        // publication completion; the missing route remains in diagnostics.
        presentationInstalled=count==members.size
        FeatureTrace.route(ROUTE,if(count>0)Stage.REGISTERED else Stage.MISSING,"presentation routes="+count)
        LogUtil.info("我的右侧菜单: DEX presentation owners="+names.size+" candidates="+members.size+" bound="+count)
    }

    @Synchronized fun installShortcuts(module: MainHook, loader: ClassLoader, audit: HookBindingAudit): Boolean {
        if (!shortcutsBound) {
            shortcutsBound = MineShortcutCleaner.install(module, loader, audit, { shortcuts }, ::discoverShortcuts)
            if (!shortcutsBound)LogUtil.info("我的快捷入口: 未匹配当前 Compose 展示合同，保留界面兜底")
        }
        return shortcutsBound
    }
}
