package com.yagay.xhongguo.hooks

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
    @Volatile private var shortcuts = emptySet<String>()
    @Volatile private var drawer = emptySet<String>()
    @Volatile var drawerBound = false
        private set
    @Volatile var shortcutsBound = false
        private set
    private var lastDrawer = ""
    private var lastShortcuts = ""
    @Volatile private var context: android.content.Context? = null
    private var reportedLabels = emptySet<String>()
    internal fun discover(labels: Set<String>) {
        val ctx = context ?: return
        val clean = labels.filter { MineMenuPolicy.isDynamicKey(MineMenuPolicy.dynamicKey(it)) }.toSet()
        synchronized(this) {
            if (reportedLabels.containsAll(clean)) return
            val ok = runCatching {
                ctx.contentResolver.call(com.yagay.xhongguo.ModuleSettingsStore.URI, "mine_drawer_discovery", null,
                    android.os.Bundle().apply { putStringArrayList("labels", ArrayList(clean)) })?.getBoolean("ok") == true
            }.getOrDefault(false)
            if (ok) {
                reportedLabels = reportedLabels + clean
                LogUtil.info("我的页面精简: 已识别右侧菜单 " + clean.sorted().joinToString(","))
            }
        }
    }
    private val shortcutDiscovery = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val reportedShortcuts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun discoverShortcuts(labels: Set<String>) {
        val ctx = context ?: return
        val fresh = labels.filter { MineMenuPolicy.isShortcutKey(MineMenuPolicy.shortcutKey(it)) }
            .filter { reportedShortcuts.add(it) }
        if (fresh.isEmpty()) return
        shortcutDiscovery.execute {
            val ok = runCatching {
                ctx.contentResolver.call(com.yagay.xhongguo.ModuleSettingsStore.URI, "mine_shortcut_discovery", null,
                    android.os.Bundle().apply { putStringArrayList("labels", ArrayList(fresh)) })?.getBoolean("ok") == true
            }.getOrDefault(false)
            if (!ok) reportedShortcuts.removeAll(fresh.toSet())
        }
    }
    fun configure(shortcutSelection: Set<String>, drawerSelection: Set<String>, ctx: android.content.Context) {
        context = ctx
        shortcuts = shortcutSelection.toSet()
        drawer = drawerSelection.toSet()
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
        removed.forEach { LogUtil.info("我的页面精简: $kind 已隐藏 $it source=native-list") }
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
    fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String?, code: Long, audit: HookBindingAudit) {
        drawerBound = false
        shortcutsBound = false
        if (pkg != TargetNames.CN_PACKAGE || version != "7.4.2.32" || code != 74232L) {
            LogUtil.info("我的页面精简: 原生列表映射仅适用已核对国版74232，保留界面兜底")
            return
        }
        fun load(name: String) = Class.forName(name, false, loader)
        try {
            val controller = load("com.dragon.read.kmp.mine.sidebar.MineSidebarController")
            val model = load("com.dragon.read.kmp.mine.model.n")
            val title = field(model, "b", String::class.java)
            val typeId = field(model, "a", java.lang.Integer::class.java)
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
            val method = listMethod(controller, "e")
            drawerBound = audit.attempt("mine-native-drawer", method.toGenericString()) {
                module.hook(method).setId("xh_mine_native_drawer").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val original = chain.proceed()
                        try {
                            val list = original as? List<*> ?: return@Hooker original
                            if (list.any { it == null || it.javaClass != model }) return@Hooker original
                            discover(list.mapNotNull { item -> MineMenuPolicy.drawerLabel(title.get(item) as? String).ifBlank { ids[typeId.get(item) as? Int].orEmpty() }.takeIf { it.isNotBlank() } }.toSet())
                            val selected = drawer
                            val removed = ArrayList<String>()
                            val filtered = list.filter { item ->
                                val text = MineMenuPolicy.drawerLabel(title.get(item) as? String)
                                val typed = ids[typeId.get(item) as? Int]
                                // Exact known label, or verified enum with no display label.
                                // An explicit protected/unknown label is never replaced by an ID guess.
                                val label = if (text.isBlank()) typed else text
                                val drop = label != null && label in selected
                                if (drop) removed.add(label!!)
                                !drop
                            }
                            report(true, list.size, removed)
                            if (removed.isEmpty()) original else filtered
                        } catch (e: Throwable) {
                            LogUtil.warn("我的页面精简: 原生右侧菜单过滤失败 " + e.javaClass.simpleName)
                            original
                        }
                    })
            }
            if (drawerBound) LogUtil.info("我的页面精简: 原生右侧菜单 Hook 已注册 MineSidebarController.e")
        } catch (e: Throwable) { LogUtil.warn("我的页面精简: 原生右侧菜单绑定失败 " + e.javaClass.simpleName) }
        shortcutsBound = MineShortcutCleaner.install(module, loader, audit, { shortcuts }, ::discoverShortcuts)
    }
}
