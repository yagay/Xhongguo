package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.MineMenuPolicy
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
    private var lastShortcuts = ""
    @Volatile private var context: android.content.Context? = null
    private val discoveryWorker=java.util.concurrent.Executors.newSingleThreadExecutor { task ->
        Thread(task,"xh-mine-discovery").apply { isDaemon=true }
    }
    private val reportedLabels=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val reportedShortcuts=java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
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
            val ok=runCatching {
                val method=if(drawerMode)"mine_drawer_discovery" else "mine_shortcut_discovery"
                ctx.contentResolver.call(com.yagay.xhongguo.ModuleSettingsStore.URI,method,null,
                    android.os.Bundle().apply { putStringArrayList("labels",ArrayList(fresh)) })?.getBoolean("ok")==true
            }.getOrDefault(false)
            if(!ok)reported.removeAll(fresh.toSet())
            else LogUtil.info("我的页面精简: 已识别菜单 "+fresh.sorted().joinToString(","))
        }
    }
    fun bindContext(ctx: android.content.Context) {
        context = ctx
    }
    private fun report(drawerMode: Boolean, original: Int, removed: List<String>) {
        val signature = "$original:" + removed.sorted().joinToString(",")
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
            val keys=if(drawerMode)MineMenuPolicy.drawer else MineMenuPolicy.shortcuts
            keys.filterValues { it==label }.keys.forEach { FeatureTrace.feature(it,Stage.APPLIED,"native list filtered",if(drawerMode)"mine-native-drawer" else "mine-native-shortcuts") }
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
                "GameCenter" to "游戏中心", "HongmanGameCenter" to "游戏中心")
            // Derive IDs from the host's enum, not hardcoded numeric values.
            val ids = enumType.enumConstants.orEmpty().mapNotNull { value ->
                val name = (value as? Enum<*>)?.name ?: return@mapNotNull null
                val label = known[name] ?: return@mapNotNull null
                (getValue.invoke(value) as? Int)?.let { it to label }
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
                            val selected=drawer
                            val discovered=linkedSetOf<String>()
                            val removed=ArrayList<String>()
                            val filtered=list.filter { item ->
                                val text=MineMenuPolicy.drawerLabel(title.get(item) as? String)
                                // Explicit labels win; use enum only when the display label is blank.
                                val label=text.ifBlank { ids[typeId.get(item) as? Int].orEmpty() }
                                if(label.isNotBlank())discovered.add(label)
                                val drop=label.isNotBlank() && label in selected
                                if(drop)removed.add(label)
                                !drop
                            }
                            discover(discovered)
                            report(true, list.size, removed)
                            if (removed.isEmpty()) original else filtered
                        } ?: original
                    })
            }
            if(drawerBound)LogUtil.info("我的页面精简: 原生右侧菜单动态合同已注册 "+method.toGenericString())
        } catch (e: Throwable) { LogUtil.warn("我的页面精简: 原生右侧菜单绑定失败 " + e.javaClass.simpleName) }
    }

    @Synchronized fun installShortcuts(module: MainHook, loader: ClassLoader, audit: HookBindingAudit): Boolean {
        if (!shortcutsBound) {
            shortcutsBound = MineShortcutCleaner.install(module, loader, audit, { shortcuts }, ::discoverShortcuts)
            if (!shortcutsBound)LogUtil.info("我的快捷入口: 未匹配当前 Compose 展示合同，保留界面兜底")
        }
        return shortcutsBound
    }
}
