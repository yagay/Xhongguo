package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.VideoMenuPolicy
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

/** Exact CN 7.4.2.32 UI capture contract. Does not alter playback or menu business state. */
internal object VideoMenuCleaner {
    @Volatile private var selected = emptySet<String>()
    @Volatile private var lastNativeEntryAt = 0L
    fun hasNativeEntrySince(gestureStart: Long): Boolean =
        gestureStart > 0L && lastNativeEntryAt >= gestureStart
    fun configure(ids: Set<String>) { selected = ids.toSet() }
    fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String?, audit: HookBindingAudit,
                settingsEnabled: () -> Boolean, openSettings: () -> Unit): Boolean {
        if (pkg != TargetNames.CN_PACKAGE || version != "7.4.2.32") return false
        return try {
            fun load(name: String) = Class.forName(name, false, loader)
            val prefix = "com.dragon.read.component.shortvideo.ssbiz.panel.more."
            val item = load("ha5.d")
            val model = load("ha5.l")
            val meta = load("ha5.j")
            val keyType = load(prefix + "state.MoreItemKey")
            val key = item.getDeclaredMethod("c").apply {
                require(returnType == keyType && !Modifier.isStatic(modifiers))
                isAccessible = true
            }
            require(keyType.isEnum)
            val fields = listOf("a","b","c","d","e").map { name ->
                model.getDeclaredField(name).apply {
                    require(type == List::class.java && !Modifier.isStatic(modifiers))
                    isAccessible = true
                }
            }
            val metadata = model.getDeclaredField("f").apply {
                require(type == meta && !Modifier.isStatic(modifiers))
                isAccessible = true
            }
            val copy = model.getDeclaredConstructor(List::class.java, List::class.java, List::class.java,
                List::class.java, List::class.java, meta).apply { isAccessible = true }
            val ui = load(prefix + "ui.MorePanelScreenKt\$a")
            val f0 = load("kotlin.jvm.functions.Function0")
            val f1 = load("kotlin.jvm.functions.Function1")
            val ctor = ui.getDeclaredConstructor(load(prefix + "state.MorePanelPresentation"),
                load("androidx.compose.ui.Modifier"), Boolean::class.javaPrimitiveType!!,
                model, Long::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!, f0, f1, f1, Long::class.javaPrimitiveType!!,
                load("androidx.compose.ui.graphics.g1"), f1).apply { isAccessible = true }
            var settings = NativeVideoMenuEntry.bind(loader,item,f0,f1)
            var lastBindAttempt = android.os.SystemClock.uptimeMillis()
            val rendered = AtomicBoolean(false)
            val failureLogged = AtomicBoolean(false)
            val firstHit = AtomicBoolean(false)
            var lastSignature = ""
            fun intercept(chain: XposedInterface.Chain, route: String, count: Int): Any? {
                val selection = selected
                val requested = settingsEnabled()
                if (requested && settings == null &&
                    android.os.SystemClock.uptimeMillis() - lastBindAttempt >= 1000L) {
                    lastBindAttempt = android.os.SystemClock.uptimeMillis()
                    settings = NativeVideoMenuEntry.bind(loader,item,f0,f1)
                }
                val addSettings = settings != null && requested
                if (firstHit.compareAndSet(false, true))
                    LogUtil.info("播放器原生菜单命中: route=$route settingsEnabled=$requested entryBound=" + (settings != null))
                if (selection.isEmpty() && !addSettings) return chain.proceed()
                var entryPrepared = false
                val replacement = try {
                    val original = chain.getArg(3)
                    if (original == null || original.javaClass != model) null else {
                        val removed = mutableListOf<String>()
                        val observed = mutableSetOf<String>()
                        val lists = fields.map { field ->
                            val source = field.get(original) as? List<*> ?: error("not a list: " + field.name)
                            val filtered = source.filter { entry ->
                                if (entry == null || entry.javaClass != item) true else {
                                    val id = (key.invoke(entry) as? Enum<*>)?.name
                                    if (id != null) observed.add(id)
                                    val drop = VideoMenuPolicy.hide(id, selection)
                                    if (drop && id != null) removed.add(id)
                                    !drop
                                }
                            }
                            if (filtered.size == source.size) source else filtered
                        }
                        val updated = lists.toMutableList()
                        val settingsArgs = if (addSettings)
                            settings?.append(updated[3], chain.getArg(7), chain.getArg(12), settingsEnabled, openSettings)
                        else null
                        if (settingsArgs != null) updated[3] = settingsArgs.items
                        if (removed.isEmpty() && settingsArgs == null) null else {
                            val filteredModel = copy.newInstance(updated[0], updated[1], updated[2], updated[3], updated[4], metadata.get(original))
                            require(chain.args.size == count)
                            val args = chain.args.toTypedArray()
                            args[3] = filteredModel
                            if (settingsArgs != null) args[12] = settingsArgs.callback
                            entryPrepared = settingsArgs != null
                            val sig = route + ":" + observed.sorted().joinToString(",") + ":" +
                                removed.sorted().joinToString(",") + ":" + entryPrepared + ":" + updated.map { it.size }
                            synchronized(this) {
                                if (sig != lastSignature) {
                                    lastSignature = sig
                                    LogUtil.info("播放器菜单清理: route=$route observed=$observed removed=$removed settings=$entryPrepared groups=" + updated.map { it.size })
                                }
                            }
                            args
                        }
                    }
                } catch (e: Throwable) {
                    LogUtil.incr("nativeVideoMenuPreparationFailed")
                    if (failureLogged.compareAndSet(false, true))
                        LogUtil.error("播放器菜单清理: 准备异常，本次保留官方菜单", e)
                    null
                }
                if (replacement == null) return chain.proceed()
                val result = chain.proceed(replacement)
                if (entryPrepared) {
                    lastNativeEntryAt = android.os.SystemClock.uptimeMillis()
                    LogUtil.incr("nativeVideoMenuSettingsDispatched")
                }
                if (selection.isNotEmpty()) LogUtil.incr("videoMenuPresentationFiltered")
                return result
            }

            // APK classes5.dex MorePanelScreenKt.a @0x31a constructs this content lambda
            // before CompositionLocalProvider renders it. This route was hit on device.
            // The public composable signature differs from the capture constructor.
            val captureInstalled = audit.attempt("video-menu-cleaner", ctor.toGenericString()) {
                module.hook(ctor).setId("xh_video_menu_presentation").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain -> intercept(chain, "capture", ctor.parameterCount) })
            }
            if (captureInstalled) {
                LogUtil.info("播放器菜单: 原生捕获 Hook 已注册；设置入口=" + (settings != null))
                // Read-only observation of the official row renderer. Never alter its arguments.
                try {
                    val row = load("ia5.i").getDeclaredMethod("a", item,
                        Boolean::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!,
                        Boolean::class.javaPrimitiveType!!, f1, load("androidx.compose.ui.graphics.g1"),
                        load("androidx.compose.runtime.Composer"), Int::class.javaPrimitiveType!!,
                        Int::class.javaPrimitiveType!!).apply {
                        require(Modifier.isStatic(modifiers) && returnType == Void.TYPE)
                        isAccessible = true
                    }
                    audit.attempt("video-menu-settings-row-observer", row.toGenericString()) {
                        module.hook(row).setId("xh_video_menu_settings_row").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                            .intercept(Hooker { chain ->
                                val ours = runCatching { settings?.isOurItem(chain.getArg(0)) == true }.getOrDefault(false)
                                val result = chain.proceed()
                                if (ours) {
                                    LogUtil.incr("nativeVideoMenuSettingsRendered")
                                    if (rendered.compareAndSet(false, true))
                                        LogUtil.info("原生菜单设置项已进入官方行渲染器: ia5.i.a")
                                }
                                result
                            })
                    }
                } catch (e: Throwable) {
                    LogUtil.warn("原生菜单设置项渲染观察不可用: " + e.javaClass.simpleName + " " + e.message)
                }
            }
            captureInstalled
        } catch (e: Throwable) {
            LogUtil.error("播放器菜单清理: APK 合同绑定失败", e)
            false
        }
    }
}
