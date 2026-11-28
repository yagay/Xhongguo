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
        try {
            val producer = load("com.dragon.read.kmp.mine.page.data.h")
            val model = load("oz5.g")
            val group = load("oz5.h\$a")
            val single = load("oz5.h\$b")
            val baseItem = load("oz5.h")
            val enumType = load("com.dragon.read.kmp.mine.config.JgZoneItemId")
            require(enumType.isEnum && baseItem.isAssignableFrom(group) && baseItem.isAssignableFrom(single))
            val title = field(model, "b", String::class.java)
            val id = field(model, "a", enumType)
            val groupItems = field(group, "a", List::class.java)
            val singleItem = field(single, "a", model)
            val groupConstructor = group.getDeclaredConstructor(List::class.java).apply { isAccessible = true }
            val method = listMethod(producer, "a", List::class.java, List::class.java,
                load("com.dragon.read.kmp.mine.page.data.n"), load("com.dragon.read.kmp.mine.page.data.f"),
                java.lang.Boolean.TYPE, java.lang.Boolean.TYPE)
            val idNames = mapOf("Order" to "订单", "Message" to "消息", "GameCenter" to "游戏", "FollowUpdate" to "追更")
            // Only accept verified presentation model types; never mutate original lists.
            fun label(item: Any?): String? {
                if (item == null || item.javaClass != model) return null
                val name = (id.get(item) as? Enum<*>)?.name
                if (name == "Appointment") return null
                val text = MineMenuPolicy.normalize(title.get(item) as? String)
                return idNames[name] ?: text
            }
            val stageSignatures = mutableMapOf<String, String>()
            fun filterPresentation(original: Any?, stage: String): Any? {
                val list = original as? List<*> ?: return original
                if (list.isEmpty()) return original
                val direct = list.all { it != null && it.javaClass == model }
                val wrapped = list.all { it != null && baseItem.isInstance(it) }
                if (!direct && !wrapped) return original
                val selected = shortcuts
                val removed = ArrayList<String>()
                val observed = ArrayList<String>()
                fun keep(item: Any?): Boolean {
                    val value = label(item) ?: return true
                    if (value in MineMenuPolicy.shortcuts.values) observed.add(value)
                    val drop = value in selected && value in MineMenuPolicy.shortcuts.values
                    if (drop) removed.add(value)
                    return !drop
                }
                val filtered = ArrayList<Any?>()
                if (direct) {
                    filtered.addAll(list.filter(::keep))
                } else {
                    for (entry in list) {
                        when (entry?.javaClass) {
                            group -> {
                                val items = groupItems.get(entry) as? List<*> ?: return original
                                if (items.any { it == null || it.javaClass != model }) return original
                                val kept = items.filter(::keep)
                                if (kept.isNotEmpty()) filtered.add(if (kept.size == items.size) entry else groupConstructor.newInstance(kept))
                            }
                            single -> if (keep(singleItem.get(entry))) filtered.add(entry)
                            else -> filtered.add(entry)
                        }
                    }
                }
                if (observed.isNotEmpty()) {
                    val signature = observed.sorted().joinToString(",") + ":" + removed.sorted().joinToString(",")
                    synchronized(stageSignatures) {
                        if (stageSignatures[stage] != signature) {
                            stageSignatures[stage] = signature
                            LogUtil.info("我的页面精简: 快捷入口阶段=$stage observed=$observed removed=$removed remaining=" +
                                observed.filterNot { it in removed })
                            val callers = Throwable().stackTrace.filter { !it.className.startsWith("com.yagay.xhongguo") }
                                .take(10).joinToString(" > ") { it.className + "." + it.methodName }
                            LogUtil.info("我的页面精简: 快捷入口调用链 $stage $callers")
                        }
                    }
                }
                if (stage == "producer") report(false, list.size, removed)
                else if (removed.isNotEmpty()) LogUtil.incr("mineShortcutPresentationFiltered")
                return if (removed.isEmpty()) original else filtered
            }
            fun installListRead(candidate: java.lang.reflect.Method, stage: String, hookId: String): Boolean =
                audit.attempt("mine-native-shortcuts", candidate.toGenericString()) {
                    candidate.isAccessible = true
                    module.hook(candidate).setId(hookId).setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain ->
                            val original = chain.proceed()
                            try { filterPresentation(original, stage) }
                            catch (e: Throwable) {
                                LogUtil.warn("我的页面精简: 快捷入口阶段失败 $stage " + e.javaClass.simpleName)
                                original
                            }
                        })
                }
            shortcutsBound = installListRead(method, "producer", "xh_mine_native_shortcuts")
            // Cover consumers reading cached presentation wrappers, not just the
            // original producer. Restrict to exact verified classes and List getters.
            val presentationTypes = listOf(group, producer,
                load("com.dragon.read.kmp.mine.page.data.n"), load("com.dragon.read.kmp.mine.page.data.f"))
            for ((typeIndex, type) in presentationTypes.withIndex()) {
                val candidates = type.declaredMethods.filter {
                    it != method && it.parameterCount == 0 && it.returnType == List::class.java &&
                        !Modifier.isStatic(it.modifiers) && !Modifier.isAbstract(it.modifiers)
                }.sortedBy { it.toGenericString() }
                for ((index, candidate) in candidates.withIndex()) {
                    if (installListRead(candidate, type.name + "." + candidate.name, "xh_mine_read_${typeIndex}_$index"))
                        LogUtil.info("我的页面精简: 快捷入口数据读取 Hook " + candidate.toGenericString())
                }
            }
            if (shortcutsBound) LogUtil.info("我的页面精简: 原生快捷入口 Hook 已注册 MineFunctionList")
        } catch (e: Throwable) { LogUtil.warn("我的页面精简: 原生快捷入口绑定失败 " + e.javaClass.simpleName) }
    }
}
