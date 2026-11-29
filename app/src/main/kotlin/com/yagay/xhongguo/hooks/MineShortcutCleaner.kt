package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.MineMenuPolicy
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** CN 74232: copy the presentation before the UI lambda is constructed.
 * No writes to final fields, no Compose masks, no ViewModel mutation. */
internal object MineShortcutCleaner {
    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                selection: () -> Set<String>, discover: (Set<String>) -> Unit): Boolean {
        return try {
            fun load(name: String) = Class.forName(name, false, loader)
            fun field(owner: Class<*>, name: String, expected: Class<*>) =
                owner.getDeclaredField(name).apply {
                    require(type == expected && !Modifier.isStatic(modifiers))
                    isAccessible = true
                }
            val model = load("oz5.g")
            val group = load("oz5.h\$a")
            val single = load("oz5.h\$b")
            val base = load("oz5.h")
            val enumType = load("com.dragon.read.kmp.mine.config.JgZoneItemId")
            val presentation = load("oz5.i")
            val prompt = load("oz5.j")
            val lambda = load("com.dragon.read.kmp.mine.page.ui.w0\$a")
            require(enumType.isEnum && base.isAssignableFrom(group) && base.isAssignableFrom(single))
            val title = field(model, "b", String::class.java)
            val id=ContractResolver.typedField(model,enumType) ?: error("shortcut enum field ambiguous")
            val groupItems=ContractResolver.typedField(group,List::class.java) ?: error("group list ambiguous")
            val singleItem=ContractResolver.typedField(single,model) ?: error("single item ambiguous")
            val items=ContractResolver.typedField(presentation,List::class.java) ?: error("presentation list ambiguous")
            val promptField=ContractResolver.typedField(presentation,prompt) ?: error("prompt ambiguous")
            val groupCtor = group.getDeclaredConstructor(List::class.java).apply { isAccessible = true }
            val copyCtor = presentation.getDeclaredConstructor(List::class.java, prompt).apply { isAccessible = true }
            val more = load("oz5.h\$c")
            require(base.isAssignableFrom(more)) { "more model not assignable to base" }
            val f0 = load("kotlin.jvm.functions.Function0")
            val f1 = load("kotlin.jvm.functions.Function1")
            val f2 = load("kotlin.jvm.functions.Function2")
            val state = load("androidx.compose.runtime.State")
            val ctor = lambda.getDeclaredConstructor(presentation, load("oz5.b0"),
                load("kotlinx.coroutines.flow.StateFlow"), load("com.dragon.read.kmp.mine.page.ui.z4"),
                state, state, f1, load("com.dragon.read.kmp.mine.page.model.MineForegroundTone"),
                f1, f2, f2, f2, f2, f0).apply { isAccessible = true }
            val disabled = AtomicBoolean(false)
            val failures = AtomicInteger()
            val seenUnknown = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            var lastSignature = ""
            fun unknown(stage: String, item: Any?) {
                val type = item?.javaClass?.name ?: "null"
                if (seenUnknown.add("$stage:$type"))
                    LogUtil.warn("我的页面精简: 保留未知入口 stage=$stage type=$type")
            }
            val bound = audit.attempt("mine-native-shortcuts", ctor.toGenericString()) {
                module.hook(ctor).setId("xh_mine_shortcut_ui_constructor").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val selected = selection()
                        if (disabled.get()) return@Hooker chain.proceed()
                        val replacement = try {
                            val original = chain.getArg(0)
                            if (original == null) {
                                LogUtil.incr("mineShortcutNullPresentation")
                                null
                            } else {
                                require(original.javaClass == presentation) { "presentation type=" + original.javaClass.name }
                                val source = items.get(original) as? List<*> ?: error("presentation.a is not List")
                                val removed = ArrayList<String>()
                                val observed = ArrayList<String>()
                                fun keep(item: Any?): Boolean {
                                    if (item == null || item.javaClass != model) {
                                        unknown("child", item)
                                        return true
                                    }
                                    val label = MineMenuPolicy.shortcutLabel((id.get(item) as? Enum<*>)?.name,
                                        title.get(item) as? String) ?: return true
                                    observed.add(label)
                                    if (label !in selected) return true
                                    removed.add(label)
                                    return false
                                }
                                val filtered = ArrayList<Any?>()
                                for (entry in source) {
                                    when (entry?.javaClass) {
                                        group -> {
                                            observed.add("推广横幅")
                                            if ("推广横幅" in selected) {
                                                removed.add("推广横幅")
                                                continue
                                            }
                                            val children = groupItems.get(entry) as? List<*>
                                            if (children == null) {
                                                unknown("group-list", entry)
                                                filtered.add(entry)
                                            } else {
                                                val kept = children.filter(::keep)
                                                if (kept.size == children.size) filtered.add(entry)
                                                else if (kept.isNotEmpty()) filtered.add(groupCtor.newInstance(kept))
                                            }
                                        }
                                        single -> if (keep(singleItem.get(entry))) filtered.add(entry)
                                        more -> {
                                            observed.add("更多功能")
                                            if ("更多功能" in selected) removed.add("更多功能")
                                            else filtered.add(entry)
                                        }
                                        else -> { unknown("entry", entry); filtered.add(entry) }
                                    }
                                }
                                discover(observed.toSet())
                                if (removed.isEmpty()) null else {
                                    val copy = copyCtor.newInstance(filtered, promptField.get(original))
                                    require(copy.javaClass==presentation && items.get(copy)===filtered &&
                                        promptField.get(copy)===promptField.get(original)) { "presentation copy contract mismatch" }
                                    require(chain.args.size == ctor.parameterCount) { "constructor argument count=" + chain.args.size }
                                    val args = chain.args.toTypedArray()
                                    args[0] = copy
                                    val sig = observed.sorted().joinToString(",") + ":" + removed.sorted().joinToString(",") + ":" + filtered.size
                                    synchronized(this) {
                                        if (sig != lastSignature) {
                                            lastSignature = sig
                                            LogUtil.info("我的页面精简: 构造展示模型 observed=$observed removed=$removed groups=${source.size}->${filtered.size} nativeEmpty=${filtered.isEmpty()}")
                                        }
                                    }
                                    LogUtil.incr("mineShortcutPresentationPrepared")
                                    args
                                }
                            }
                        } catch (e: Throwable) {
                            val count = failures.incrementAndGet()
                            LogUtil.error("我的页面精简: 构造展示模型准备失败 count=$count", e)
                            if (count >= 3 && disabled.compareAndSet(false, true))
                                LogUtil.incr("mineShortcutProtectionDisabled")
                            null
                        }
                        // Call original constructor exactly once. Its final capture
                        // owns the independent model for all subsequent recompositions.
                        if (replacement == null) chain.proceed() else {
                            val result = chain.proceed(replacement)
                            failures.set(0)
                            LogUtil.incr("mineShortcutPresentationFiltered")
                            result
                        }
                    })
            }
            if (bound) LogUtil.info("我的页面精简: 原生快捷入口 Hook 已注册 w0\$a constructor")
            bound
        } catch (e: Throwable) {
            LogUtil.error("我的页面精简: 快捷入口绑定失败", e)
            false
        }
    }
}
