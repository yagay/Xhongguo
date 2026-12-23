package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.SurfaceAllowlist
import io.github.libxposed.api.XposedInterface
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
    private var lastDrawer = ""
    private var lastDrawerEvidence = ""
    private var lastShortcuts = ""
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
                val merged=(fresh+existing).distinctBy(MineMenuPolicy::recordToken).take(limit).toSet()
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
                    val prefs=com.yagay.xhongguo.ModuleSettingsStore.prefs(ctx)
                    val token=MineMenuPolicy.token(setting)
                    !prefs.contains(setting) && (token==null || prefs.all.keys.none { MineMenuPolicy.token(it)==token })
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
    private fun report(drawerMode: Boolean, original: Int, removed: List<String>) {
        val signature = "$original:" + removed.sorted().joinToString(",")
        // Per-feature evidence must survive repeated identical lists and a settings revision.
        removed.forEach { label ->
            val keys=if(drawerMode)MineMenuPolicy.drawer else MineMenuPolicy.shortcuts
            keys.keys.filter { MineMenuPolicy.token(it)==label }.forEach { FeatureTrace.featureBatched(it,Stage.APPLIED,"native list filtered",if(drawerMode)"mine-native-drawer" else "mine-native-shortcuts") }
        }
        synchronized(this) {
            if (drawerMode) {
                if (signature == lastDrawer) return
                lastDrawer = signature
            } else {
                if (signature == lastShortcuts) return
                lastShortcuts = signature
            }
        }
        val kind = if (drawerMode) "右侧菜单" else "快捷入口"
        LogUtil.info("我的页面精简: 原生" + kind + "列表 size=$original removed=${removed.size}")
        removed.forEach { label->
            LogUtil.info("我的页面精简: $kind 已隐藏 $label source=native-list")
        }
        if (removed.isNotEmpty()) LogUtil.incr(if (drawerMode) "mineNativeDrawerFiltered" else "mineNativeShortcutFiltered")
    }
    private fun field(type: Class<*>, name: String, valueType: Class<*>): java.lang.reflect.Field =
        type.getDeclaredField(name).apply {
            require(this.type == valueType && !Modifier.isStatic(modifiers))
            isAccessible = true
        }
    private fun listMethod(type: Class<*>, name: String, vararg params: Class<*>): java.lang.reflect.Method =
        type.getDeclaredMethod(name, *params).apply {
            require(returnType == List::class.java && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers))
            isAccessible = true
        }
    fun install(module: MainHook, loader: ClassLoader, pkg: String, audit: HookBindingAudit) {
        if(pkg!=TargetNames.CN_PACKAGE || drawerBound)return
        // Sidebar and shortcut presentation are independent structural contracts.
        // The shortcut installer validates the complete capture and model shape.
        fun load(name: String) = Class.forName(name, false, loader)
        try {
            val controller = load("com.dragon.read.kmp.mine.sidebar.MineSidebarController")
            val fallback=SidebarModelContract.auditedFallback(loader)
            val enumType = load("com.dragon.read.rpc.model.MyTabCellType")
            val getValue = enumType.getMethod("getValue")
            require(enumType.isEnum && getValue.returnType == Integer.TYPE)
            val known = mapOf("CreationCenter" to "创作者中心", "CreatorCenter" to "创作者中心",
                "DouyinWallet" to "我的钱包", "MemberCenter" to "会员中心",
                "GameCenter" to "游戏中心", "HongmanGameCenter" to "游戏中心",
                "AddFriend" to "添加好友", "Setting" to "设置", "Scanner" to "扫一扫",
                "WatchPreferences" to "看剧偏好", "Download" to "我的下载", "MyComment" to "我的评论",
                "FeedbackHelp" to "用户反馈")
            // Derive IDs from the host's enum, not hardcoded numeric values.
            val enumIds = enumType.enumConstants.orEmpty().mapNotNull { value ->
                val name = (value as? Enum<*>)?.name ?: return@mapNotNull null
                (getValue.invoke(value) as? Int)?.let { it to name }
            }.groupBy({it.first},{it.second})
            val ambiguousIds=enumIds.filterValues { it.distinct().size>1 }.keys
            val ids=enumIds.mapNotNull { (id,names)->
                names.distinct().singleOrNull()?.let { name->known[name]?.let { id to it } }
            }.toMap()
            val method=controller.declaredMethods.single {
                it.returnType==List::class.java && it.parameterCount==0 &&
                    !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers) &&
                    !it.isSynthetic && !it.isBridge
            }.apply { isAccessible=true }
            drawerBound = audit.attempt("mine-native-drawer", method.toGenericString()) {
                NativeHookRegistrar.install(module,method,"xh_mine_native_drawer",Hooker { chain ->
                        val original = chain.proceed()
                        FeatureFaultGuard.prepare("mine-sidebar-model") {
                            val list=original as? List<*> ?: return@prepare null
                            val binding=SidebarModelContract.current(loader) ?: fallback ?: return@prepare null
                            if(list.any { it==null || it.javaClass!=binding.model })return@prepare null
                            val title=binding.title;val typeId=binding.id
                            val snapshot=MineUiCleaner.selection
                            val allowed=snapshot.drawerAllow
                            val selected=allowed ?: snapshot.drawer
                            val discovered=linkedSetOf<String>()
                            val duplicateIds=list.mapNotNull { typeId.get(it) as? Int }.groupingBy { it }.eachCount().filterValues { it>1 }.keys
                            val evidence=ArrayList<String>()
                            val filtered=NativeMenuFilter.filter(list,{ item->
                                val text=MineMenuPolicy.drawerLabel(title.get(item) as? String)
                                // Verified native type wins over server/locale display title.
                                val nativeId=typeId.get(item) as? Int ?:return@filter null
                                if(nativeId in ambiguousIds || nativeId in duplicateIds) {
                                    evidence.add("id=$nativeId result=ambiguous")
                                    return@filter null
                                }
                                val known=ids[nativeId]
                                val record=MineMenuPolicy.nativeDrawerRecord(nativeId,text)
                                if(known==null && record!=null)discovered.add(record)
                                val token=MineMenuPolicy.drawerToken(nativeId,known,snapshot.drawerConfiguredIds)
                                if(allowed!=null && (known in MineMenuPolicy.protectedDrawer || text in MineMenuPolicy.protectedDrawer))
                                    return@filter null
                                evidence.add("id=$nativeId recognized=${known!=null || record!=null || token in snapshot.drawerConfiguredIds} selected=${token!=null && token in selected} source=${if(token in snapshot.drawerConfiguredIds) "native-id" else if(known!=null) "native-enum" else "discovered-id"}")
                                token
                            },{ SurfaceAllowlist.hide(it,selected,allowed!=null) }) { _,label->if(!label.startsWith("@"))discovered.add(label) }
                            val signature=evidence.joinToString(";")
                            synchronized(this) {
                                if(lastDrawerEvidence!=signature) {
                                    lastDrawerEvidence=signature
                                    evidence.forEach { LogUtil.info("我的侧边菜单原生识别: "+it) }
                                }
                            }
                            discover(discovered)
                            report(true,list.size,filtered.removed)
                            filtered.items
                        } ?: original
                    })
            }
            if(drawerBound)LogUtil.info("我的页面精简: 原生右侧菜单动态合同已注册 "+method.toGenericString())
        } catch (e: Throwable) { LogUtil.warn("我的页面精简: 原生右侧菜单绑定失败 " + e.javaClass.simpleName) }
    }

    @Synchronized fun installShortcuts(module: MainHook, loader: ClassLoader, audit: HookBindingAudit): Boolean {
        if (!shortcutsBound) {
            shortcutsBound = MineShortcutCleaner.install(module, loader, audit, { MineUiCleaner.selection }, ::discoverShortcuts)
            if (!shortcutsBound)LogUtil.info("我的快捷入口: 未匹配当前 Compose 展示合同，保留官方入口")
        }
        return shortcutsBound
    }
}
