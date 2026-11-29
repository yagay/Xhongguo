package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.VideoMenuPolicy
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean

/** Verified native menu capture and optional external settings action. */
internal object VideoMenuCleaner {
    @Volatile private var selected = emptySet<String>()
    @Volatile private var lastNativeEntryAt = 0L
    @Volatile private var nativeCaptureBound=false
    fun nativeCaptureInstalled()=nativeCaptureBound
    fun hasNativeEntrySince(gestureStart: Long): Boolean =
        gestureStart > 0L && lastNativeEntryAt >= gestureStart
    fun configure(ids: Set<String>) { selected = ids.toSet() }
    fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String?, audit: HookBindingAudit,
                settingsEnabled: () -> Boolean, openSettings: () -> Unit): Boolean {
        if(pkg!=TargetNames.CN_PACKAGE)return false
        return try {
            fun load(name:String)=Class.forName(name,false,loader)
            val contract=MoreMenuContract.resolve(loader) ?: run { FeatureTrace.route("video-menu-cleaner",Stage.MISSING,"MorePanelScreenKt capture contract");return false }
            val model=contract.model
            val ctor=contract.capture
            val f0=contract.f0
            val f1=contract.f1
            // Independently verify the native external action for each APK.
            val itemName=when {
                model.name=="uh5.l" -> "uh5.d"
                model.name=="ha5.l" -> "ha5.d"
                else -> null
            }
            val item=itemName?.let { runCatching { load(it) }.getOrNull() }
            fun bindSettings()=item?.let { NativeVideoMenuEntry.bind(loader,it,f0,f1) }
            var settings=bindSettings()
            var lastBindAttempt = android.os.SystemClock.uptimeMillis()
            val rendered = AtomicBoolean(false)
            val firstHit = AtomicBoolean(false)
            var lastSignature = ""
            fun intercept(chain: XposedInterface.Chain, route: String, count: Int): Any? {
                val selection = selected
                FeatureTrace.route("video-menu-cleaner",Stage.TRIGGERED,route)
                val requested = settingsEnabled()
                if (requested && item!=null && settings == null &&
                    android.os.SystemClock.uptimeMillis() - lastBindAttempt >= 1000L) {
                    lastBindAttempt = android.os.SystemClock.uptimeMillis()
                    settings = bindSettings()
                }
                val addSettings = settings != null && requested
                if (firstHit.compareAndSet(false, true))
                    LogUtil.info("播放器原生菜单命中: route=$route settingsEnabled=$requested entryBound=" + (settings != null))
                if ((selection.isEmpty() && !addSettings) || !FeatureFaultGuard.available("video-menu-model")) return chain.proceed()
                var entryPrepared = false
                var preparedRemoved=emptyList<String>()
                val replacement = FeatureFaultGuard.prepare("video-menu-model") {
                    val original = chain.getArg(3)
                    if (original == null || original.javaClass != model) null else {
                        val fields=contract.orderedFields() ?: return@prepare null
                        val removed = mutableListOf<String>()
                        val observed = mutableSetOf<String>()
                        val lists = fields.map { field ->
                            val source = field.get(original) as? List<*> ?: error("not a list: " + field.name)
                            val filtered = source.filter { entry ->
                                if (entry == null) true else {
                                    val id = contract.id(entry)
                                    if (id != null) { observed.add(id);if(id in VideoMenuPolicy.items)FeatureTrace.feature(VideoMenuPolicy.key(id),Stage.MATCHED,entry.javaClass.name,"video-menu-cleaner") }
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
                            val filteredModel=contract.replacement(original,updated,fields) ?: error("菜单模型字段顺序未验证")
                            require(chain.args.size == count)
                            val args = chain.args.toTypedArray()
                            args[3] = filteredModel
                            if (settingsArgs != null) args[12] = settingsArgs.callback
                            entryPrepared = settingsArgs != null
                            preparedRemoved=removed.toList()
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
                }
                if (replacement == null) return chain.proceed()
                val result = chain.proceed(replacement)
                for(id in preparedRemoved)FeatureTrace.feature(VideoMenuPolicy.key(id),Stage.APPLIED,"native menu model dispatched","video-menu-cleaner")
                if (entryPrepared) {
                    FeatureTrace.feature("video_longpress_settings",Stage.APPLIED,"native menu model dispatched","video-menu-settings")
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
            nativeCaptureBound=captureInstalled
            if (captureInstalled) {
                LogUtil.info("播放器菜单: 动态合同已注册 model="+model.name+"；设置入口="+(settings!=null))
                // Read-only observation of the official row renderer. Never alter its arguments.
                if(item!=null)try {
                    val modern=item.name=="uh5.d"
                    val row = load(if(modern)"vh5.i" else "ia5.i").getDeclaredMethod("a", item,
                        Boolean::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!,
                        Boolean::class.javaPrimitiveType!!, f1, load(if(modern)"androidx.compose.ui.graphics.h1" else "androidx.compose.ui.graphics.g1"),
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
                                        LogUtil.info("原生菜单设置项已进入官方行渲染器: "+row.declaringClass.name+".a")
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
