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
            val model = load("oz5.g")
            val group = load("oz5.h\$a")
            val single = load("oz5.h\$b")
            val baseItem = load("oz5.h")
            val enumType = load("com.dragon.read.kmp.mine.config.JgZoneItemId")
            val presentation = load("oz5.i")
            val prompt = load("oz5.j")
            require(enumType.isEnum && baseItem.isAssignableFrom(group) && baseItem.isAssignableFrom(single))
            val title = field(model, "b", String::class.java)
            val id = field(model, "a", enumType)
            val groupItems = field(group, "a", List::class.java)
            val singleItem = field(single, "a", model)
            val itemsField = field(presentation, "a", List::class.java)
            val promptField = field(presentation, "b", prompt)
            val groupConstructor = group.getDeclaredConstructor(List::class.java).apply { isAccessible = true }
            val copyConstructor = presentation.getDeclaredConstructor(List::class.java, prompt).apply { isAccessible = true }
            val ui = load("com.dragon.read.kmp.mine.page.ui.w0")
            val tone = load("com.dragon.read.kmp.mine.page.model.MineForegroundTone")
            val flow = load("kotlinx.coroutines.flow.StateFlow")
            val state = load("androidx.compose.runtime.State")
            val f0 = load("kotlin.jvm.functions.Function0")
            val f1 = load("kotlin.jvm.functions.Function1")
            val f2 = load("kotlin.jvm.functions.Function2")
            val modifier = load("androidx.compose.ui.Modifier")
            val composer = load("androidx.compose.runtime.Composer")
            val int = Integer.TYPE
            // classes6.dex: KmpMineFunctionList.kt:93. o2.d calls this method
            // with oz5.i; w0$a and a0 read its List field directly.
            val render = ui.getDeclaredMethod("a", presentation, tone, flow, state, state,
                load("com.dragon.read.kmp.mine.page.ui.z4"), load("oz5.b0"),
                f1, f2, f2, f1, f2, f2, f0, modifier, composer, int, int, int)
            require(Modifier.isStatic(render.modifiers) && render.returnType == Void.TYPE)
            render.isAccessible = true
            val failures = java.util.concurrent.atomic.AtomicInteger()
            val disabled = java.util.concurrent.atomic.AtomicBoolean()
            var signature = ""
            shortcutsBound = audit.attempt("mine-native-shortcuts", render.toGenericString()) {
                module.hook(render).setId("xh_mine_compose_shortcuts").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        if (disabled.get() || shortcuts.isEmpty()) return@Hooker chain.proceed()
                        val replacement = try {
                            val original = chain.getArg(0)
                            if (original == null || original.javaClass != presentation) error("unexpected presentation")
                            val source = itemsField.get(original) as? List<*> ?: error("missing list")
                            require(source.all { it != null && baseItem.isInstance(it) })
                            val selected = shortcuts
                            val observed = ArrayList<String>()
                            val removed = ArrayList<String>()
                            fun keep(item: Any?): Boolean {
                                require(item != null && item.javaClass == model)
                                val name = (id.get(item) as? Enum<*>)?.name
                                val label = MineMenuPolicy.shortcutLabel(name, title.get(item) as? String)
                                    ?: return true
                                observed.add(label)
                                if (label !in selected) return true
                                removed.add(label)
                                return false
                            }
                            val filtered = ArrayList<Any?>()
                            for (entry in source) {
                                when (entry?.javaClass) {
                                    group -> {
                                        val children = groupItems.get(entry) as? List<*> ?: error("missing group")
                                        val kept = children.filter(::keep)
                                        if (kept.isNotEmpty()) filtered.add(if (kept.size == children.size) entry else groupConstructor.newInstance(kept))
                                    }
                                    single -> if (keep(singleItem.get(entry))) filtered.add(entry)
                                    else -> filtered.add(entry)
                                }
                            }
                            val sig = observed.sorted().joinToString(",") + ":" + removed.sorted().joinToString(",")
                            synchronized(this) {
                                if (signature != sig) {
                                    signature = sig
                                    LogUtil.info("我的页面精简: Compose快捷入口 observed=$observed removed=$removed remaining=" +
                                        observed.filterNot { it in removed })
                                }
                            }
                            val result = if (removed.isEmpty()) null else {
                                val copy = copyConstructor.newInstance(filtered, promptField.get(original))
                                require(copy.javaClass == presentation) { "unexpected copy type" }
                                // API 102 exposes indexed arguments via getArg. Do not cast
                                // Chain.args (a List on modern libxposed) to an array.
                                val args = Array<Any?>(render.parameterCount) { chain.getArg(it) }
                                args[0] = copy
                                val dirtyIndex = render.parameterCount - 3
                                require(dirtyIndex == 16 && render.parameterTypes[dirtyIndex] == Integer.TYPE)
                                val dirty = args[dirtyIndex] as? Int
                                    ?: error("invalid Compose dirty flag type: " + args[dirtyIndex]?.javaClass?.name)
                                args[dirtyIndex] = dirty and 0xE.inv()
                                LogUtil.incr("mineShortcutPresentationPrepared")
                                args
                            }
                            failures.set(0)
                            result
                        } catch (e: Throwable) {
                            val count = failures.incrementAndGet()
                            LogUtil.error("我的页面精简: Compose快捷入口过滤失败 count=$count", e)
                            if (count >= 3 && disabled.compareAndSet(false, true))
                                LogUtil.warn("我的页面精简: Compose快捷入口保护性停用，本进程保留官方界面")
                            null
                        }
                        // Never catch host execution and never call it twice.
                        if (replacement == null) chain.proceed() else {
                            val result = chain.proceed(replacement)
                            LogUtil.incr("mineShortcutPresentationFiltered")
                            result
                        }
                    })
            }
            if (shortcutsBound) LogUtil.info("我的页面精简: 原生快捷入口 Hook 已注册 Compose MineFunctionList w0.a")
        } catch (e: Throwable) { LogUtil.warn("我的页面精简: Compose快捷入口绑定失败 " + e.javaClass.simpleName) }
    }
}
