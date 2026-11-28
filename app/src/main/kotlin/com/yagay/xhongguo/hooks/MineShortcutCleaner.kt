package com.yagay.xhongguo.hooks

import android.os.Looper
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.MineMenuPolicy
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

/** CN 74232: filter only the UI lambda's captured presentation, before native
 * empty-list handling, measurement and LazyRow creation. Never change the
 * ViewModel, original list, Composer arguments or dirty masks. */
internal object MineShortcutCleaner {
    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                selection: () -> Set<String>): Boolean {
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
            val capture = field(lambda, "a", presentation)
            val title = field(model, "b", String::class.java)
            val id = field(model, "a", enumType)
            val groupItems = field(group, "a", List::class.java)
            val singleItem = field(single, "a", model)
            val items = field(presentation, "a", List::class.java)
            val promptField = field(presentation, "b", prompt)
            val groupCtor = group.getDeclaredConstructor(List::class.java).apply { isAccessible = true }
            val copyCtor = presentation.getDeclaredConstructor(List::class.java, prompt).apply { isAccessible = true }
            val render = lambda.getDeclaredMethod("invoke", Any::class.java, Any::class.java, Any::class.java)
            require(!Modifier.isStatic(render.modifiers) && render.returnType == Any::class.java)
            render.isAccessible = true
            val disabled = AtomicBoolean(false)
            var lastSignature = ""
            fun disable(reason: String, e: Throwable) {
                if (disabled.compareAndSet(false, true)) {
                    LogUtil.error("我的页面精简: 快捷入口首次异常保护停用 $reason", e)
                    LogUtil.incr("mineShortcutProtectionDisabled")
                }
            }
            val bound = audit.attempt("mine-native-shortcuts", render.toGenericString()) {
                module.hook(render).setId("xh_mine_shortcut_ui_capture").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain ->
                        val selected = selection()
                        val receiver = chain.thisObject
                        if (disabled.get() || selected.isEmpty() || receiver == null ||
                            receiver.javaClass != lambda || Looper.myLooper() != Looper.getMainLooper())
                            return@Hooker chain.proceed()
                        var original: Any? = null
                        var replaced = false
                        try {
                            original = capture.get(receiver)
                            require(original != null && original.javaClass == presentation)
                            val source = items.get(original) as? List<*> ?: error("missing presentation list")
                            require(source.all { it != null && base.isInstance(it) })
                            val removed = ArrayList<String>()
                            val observed = ArrayList<String>()
                            fun keep(item: Any?): Boolean {
                                require(item != null && item.javaClass == model)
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
                                        val children = groupItems.get(entry) as? List<*> ?: error("missing group")
                                        val kept = children.filter(::keep)
                                        if (kept.isNotEmpty()) filtered.add(if (kept.size == children.size) entry else groupCtor.newInstance(kept))
                                    }
                                    single -> if (keep(singleItem.get(entry))) filtered.add(entry)
                                    else -> filtered.add(entry)
                                }
                            }
                            if (removed.isNotEmpty()) {
                                val copy = copyCtor.newInstance(filtered, promptField.get(original))
                                require(copy.javaClass == presentation)
                                // This synthetic field belongs only to the renderer lambda.
                                // Its nested LazyRow lambda captures the copied model.
                                capture.set(receiver, copy)
                                replaced = true
                                check(capture.get(receiver) === copy)
                                val sig = observed.sorted().joinToString(",") + ":" + removed.sorted().joinToString(",")
                                if (sig != lastSignature) {
                                    lastSignature = sig
                                    LogUtil.info("我的页面精简: UI列表过滤 observed=$observed removed=$removed groups=${source.size}->${filtered.size} nativeEmpty=${filtered.isEmpty()}")
                                }
                                LogUtil.incr("mineShortcutPresentationPrepared")
                            }
                        } catch (e: Throwable) {
                            if (replaced) {
                                try { capture.set(receiver, original); replaced = false }
                                catch (restore: Throwable) { disable("restore", restore); throw restore }
                            }
                            disable("prepare", e)
                        }
                        // Never retry a Compose invocation or suppress a host exception.
                        try {
                            val result = chain.proceed()
                            if (replaced) LogUtil.incr("mineShortcutPresentationFiltered")
                            result
                        } finally {
                            if (replaced) {
                                try { capture.set(receiver, original) }
                                catch (e: Throwable) { disable("restore", e); throw e }
                            }
                        }
                    })
            }
            if (bound) LogUtil.info("我的页面精简: 原生快捷入口 Hook 已注册 w0\$a.invoke UI capture")
            bound
        } catch (e: Throwable) {
            LogUtil.error("我的页面精简: 快捷入口绑定失败", e)
            false
        }
    }
}
