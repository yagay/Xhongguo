package com.yagay.xhongguo.hooks

import android.content.Context
import android.os.Bundle
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.VideoMenuPolicy
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.util.concurrent.atomic.AtomicBoolean

/** Verified native menu capture and optional external settings action. */
internal object VideoMenuCleaner {
    private data class Filter(val hidden:Set<String>,val allowlist:Boolean)
    @Volatile private var filter=Filter(emptySet(),false)
    private val discoveryWorker=java.util.concurrent.Executors.newSingleThreadExecutor { task->
        Thread(task,"xh-video-menu-discovery").apply { isDaemon=true }
    }
    private val reported=linkedSetOf<String>()
    private fun discover(context:Context?,ids:List<String?>) {
        val app=context?.applicationContext ?:return
        val proposed=synchronized(reported) {
            VideoMenuPolicy.newKeys(VideoMenuPolicy.discover(ids),reported).also { reported.addAll(it) }
        }
        if(proposed.isEmpty())return
        discoveryWorker.execute {
            val ok=runCatching {
                app.contentResolver.call(ModuleSettingsStore.URI,"video_menu_discovery",null,Bundle().apply {
                    putStringArrayList("keys",ArrayList(proposed))
                })?.getBoolean("ok")==true
            }.getOrDefault(false)
            if(ok)FeatureTrace.route("video-menu-discovery",Stage.MATCHED,"native IDs registered for settings: "+proposed.size)
            else synchronized(reported) { reported.removeAll(proposed.toSet()) }
        }
    }
    @Volatile private var lastNativeEntryAt = 0L
    @Volatile private var lastNativeRevealAt=0L
    @Volatile private var nativeCaptureBound=false
    fun nativeCaptureInstalled()=nativeCaptureBound
    fun hasNativeEntrySince(gestureStart: Long): Boolean =
        gestureStart > 0L && lastNativeEntryAt >= gestureStart
    fun hasNativeRevealSince(gestureStart:Long)=gestureStart>0L && lastNativeRevealAt>=gestureStart
    fun configure(ids: Set<String>, allowlistMode:Boolean=false) { filter=Filter(ids.toSet(),allowlistMode) }
    fun install(module: MainHook, loader: ClassLoader, pkg: String, version: String?, audit: HookBindingAudit,
                settingsEnabled: () -> Boolean, openSettings: () -> Unit, context:()->Context?): Boolean {
        if(pkg!=TargetNames.CN_PACKAGE)return false
        return try {
            val contract=MoreMenuContract.resolve(loader) ?: run { FeatureTrace.route("video-menu-cleaner",Stage.MISSING,"MorePanelScreenKt capture contract");return false }
            val model=contract.model
            val ctor=contract.capture
            val f0=contract.f0
            val f1=contract.f1
            var settings:NativeVideoMenuEntry?=null
            var reveal:NativeVideoMenuEntry?=null
            var rowRegistered=false
            var lastBindAttempt = -1000L
            var bindFailures = 0
            var lastBindFailureLog = 0L
            val rendered = AtomicBoolean(false)
            val firstHit = AtomicBoolean(false)
            var lastSignature = ""
            var runtimeEvidenceLogged=false
            fun inspectNativeItems(groups:List<List<*>>) {
                if(runtimeEvidenceLogged)return
                val samples=groups.flatMap { it }.filterNotNull().distinctBy { it.javaClass.name }.take(6)
                if(samples.isEmpty())return
                runtimeEvidenceLogged=true
                samples.forEach { sample ->
                    runCatching {
                        val type=sample.javaClass
                        val constructors=type.declaredConstructors.map { ctor ->
                            ctor.parameterTypes.joinToString(",",prefix="(",postfix=")") { it.name }
                        }.take(5)
                        val fields=type.declaredFields.filterNot { java.lang.reflect.Modifier.isStatic(it.modifiers) }
                            .take(16).map { it.name+":"+it.type.name }
                        LogUtil.info("菜单运行时合同样本: class="+type.name+
                            " constructors="+constructors+" fields="+fields)
                    }.onFailure { LogUtil.warn("菜单运行时合同检查失败: "+it.javaClass.simpleName) }
                }
            }

            fun bindSettings():NativeVideoMenuEntry? {
                val entry=NativeVideoMenuEntry.bind(loader,f0,f1) ?: return null
                reveal=NativeVideoMenuEntry.bind(loader,f0,f1,reveal=true)
                val row=entry.row
                if(rowRegistered)return entry
                val registered=audit.attempt("video-menu-settings-row-observer",row.toGenericString()) {
                    NativeHookRegistrar.install(module,row,"xh_video_menu_settings_row",Hooker { chain ->
                        val ours=runCatching { entry.isOurItem(chain.getArg(0)) }.getOrDefault(false)
                        val revealRow=runCatching { reveal?.isOurItem(chain.getArg(0))==true }.getOrDefault(false)
                        val result=chain.proceed()
                        if(revealRow)LogUtil.incr("nativeVideoMenuRevealRendered")
                        if(ours) {
                            LogUtil.incr("nativeVideoMenuSettingsRendered")
                            if(rendered.compareAndSet(false,true))
                                LogUtil.info("原生菜单设置项已进入官方行渲染器: "+row.declaringClass.name+"."+row.name)
                        }
                        result
                    })
                }
                rowRegistered=registered
                // Row observation is diagnostic; the model and event contracts were already verified.
                if(!registered)LogUtil.warn("原生菜单设置行观察器未绑定，保留已验证的菜单入口")
                return entry
            }
            fun intercept(chain: XposedInterface.Chain, route: String, count: Int): Any? {
                val revealed=ControlRevealController.revealed()
                val snapshot=filter
                val selection=if(revealed)emptySet() else snapshot.hidden
                val allowlistActive=snapshot.allowlist && !revealed
                FeatureTrace.route("video-menu-cleaner",Stage.TRIGGERED,route)
                val requested = settingsEnabled()
                val revealRequested=ControlRevealController.menuEnabled()
                if ((requested || revealRequested) && (settings == null || revealRequested && reveal==null) &&
                    android.os.SystemClock.uptimeMillis() - lastBindAttempt >= 1000L) {
                    lastBindAttempt = android.os.SystemClock.uptimeMillis()
                    settings = bindSettings()
                    if(settings==null) {
                        bindFailures++
                        if(lastBindAttempt-lastBindFailureLog>=30000L) {
                            lastBindFailureLog=lastBindAttempt
                            LogUtil.warn("原生菜单入口未绑定: attempts="+bindFailures+"; 官方菜单清理继续工作")
                        }
                    } else bindFailures=0
                }
                val addSettings = settings != null && requested
                val addReveal = reveal != null && revealRequested
                if (firstHit.compareAndSet(false, true))
                    LogUtil.info("播放器原生菜单命中: route=$route settingsEnabled=$requested entryBound=" + (settings != null))
                if (!FeatureFaultGuard.available("video-menu-model")) return chain.proceed()
                var entryPrepared = false
                var revealPrepared=false
                var preparedRemoved=emptyList<String>()
                val replacement = FeatureFaultGuard.prepare("video-menu-model") {
                    val original = chain.getArg(3)
                    if (original == null || original.javaClass != model) null else {
                        val fields=contract.orderedFields() ?: return@prepare null
                        val removed = mutableListOf<String>()
                        val observed = mutableSetOf<String>()
                        val sources=fields.map { field->
                            field.get(original) as? List<*> ?: return@prepare null
                        }
                        if(sources.any { it.size>64 })return@prepare null
                        if(requested || revealRequested)inspectNativeItems(sources)
                        val ids=sources.map { list->list.map(contract::id) }
                        val allIds=ids.flatten()
                        discover(context(),allIds)
                        val unique=allIds.filterNotNull().groupingBy { it }.eachCount()
                        if(selection.isEmpty() && !addSettings && !addReveal)return@prepare null
                        val lists=sources.mapIndexed { index,source->
                            val all=source.indices.toList()
                            val filtered=NativeMenuFilter.filter(all,{ ids[index][it] },{ id->unique[id]==1 && id in selection }) { position,id->
                                observed.add(id)
                                val key=if(id in VideoMenuPolicy.items)VideoMenuPolicy.key(id) else VideoMenuPolicy.discoveredKey(id)
                                if(key!=null)FeatureTrace.feature(key,Stage.MATCHED,source[position]?.javaClass?.name.orEmpty(),"video-menu-cleaner")
                            }
                            removed.addAll(filtered.removed)
                            if(filtered.removed.isEmpty())source else filtered.items.map { source[it] }
                        }
                        // Preserve evidence from every native section before applying user filters.
                        val hostItems = sources.flatten()
                        val updated = lists.toMutableList()
                        val settingsArgs = if (addSettings)
                            settings?.append(updated[3], hostItems, chain.getArg(7), chain.getArg(12), settingsEnabled, openSettings)
                        else null
                        if (settingsArgs != null) updated[3] = settingsArgs.items
                        val revealArgs=if(addReveal)reveal?.append(updated[3],hostItems,chain.getArg(7),
                            settingsArgs?.callback ?: chain.getArg(12),ControlRevealController::menuEnabled,ControlRevealController.captureToggle()) else null
                        if(revealArgs!=null)updated[3]=revealArgs.items
                        if (removed.isEmpty() && settingsArgs == null && revealArgs==null) null else {
                            val filteredModel=contract.replacement(original,updated,fields) ?: error("菜单模型字段顺序未验证")
                            require(chain.args.size == count)
                            val args = chain.args.toTypedArray()
                            args[3] = filteredModel
                            if(revealArgs!=null)args[12]=revealArgs.callback
                            else if (settingsArgs != null) args[12] = settingsArgs.callback
                            entryPrepared = settingsArgs != null
                            revealPrepared=revealArgs!=null
                            preparedRemoved=removed.toList()
                            val sig = route + ":" + observed.sorted().joinToString(",") + ":" +
                                removed.sorted().joinToString(",") + ":" + entryPrepared + ":" + revealPrepared + ":" + updated.map { it.size }
                            synchronized(this) {
                                if (sig != lastSignature) {
                                    lastSignature = sig
                                    LogUtil.info("播放器菜单清理: route=$route observed=$observed removed=$removed settings=$entryPrepared reveal=$revealPrepared groups=" + updated.map { it.size })
                                }
                            }
                            args
                        }
                    }
                }
                if (replacement == null) return chain.proceed()
                val result = chain.proceed(replacement)
                for(id in preparedRemoved) {
                    val key=if(id in VideoMenuPolicy.items)VideoMenuPolicy.key(id) else VideoMenuPolicy.discoveredKey(id)
                    if(key!=null)FeatureTrace.feature(key,Stage.APPLIED,"native menu model dispatched","video-menu-cleaner")
                    if(allowlistActive)FeatureTrace.featureBatched(VideoMenuPolicy.ALLOWLIST,Stage.APPLIED,"selected mode filtered a unique menu item","video-menu-cleaner")
                }
                if (entryPrepared) {
                    FeatureTrace.feature("video_longpress_settings",Stage.APPLIED,"native menu model dispatched","video-menu-settings")
                    lastNativeEntryAt = android.os.SystemClock.uptimeMillis()
                    LogUtil.incr("nativeVideoMenuSettingsDispatched")
                }
                if(revealPrepared) {
                    lastNativeRevealAt=android.os.SystemClock.uptimeMillis()
                    FeatureTrace.feature(com.yagay.xhongguo.VideoGesturePolicy.MENU,Stage.APPLIED,"native menu model dispatched","video-menu-settings")
                    LogUtil.incr("nativeVideoMenuRevealDispatched")
                }
                if (selection.isNotEmpty() || allowlistActive) LogUtil.incr("videoMenuPresentationFiltered")
                return result
            }

            // APK classes5.dex MorePanelScreenKt.a @0x31a constructs this content lambda
            // before CompositionLocalProvider renders it. This route was hit on device.
            // The public composable signature differs from the capture constructor.
            val captureInstalled = audit.attempt("video-menu-cleaner", ctor.toGenericString()) {
                NativeHookRegistrar.install(module,ctor,"xh_video_menu_presentation",Hooker { chain -> intercept(chain, "capture", ctor.parameterCount) })
            }
            nativeCaptureBound=captureInstalled
            if (captureInstalled) LogUtil.info("播放器菜单: 动态合同已注册 model="+model.name)
            captureInstalled
        } catch (e: Throwable) {
            LogUtil.error("播放器菜单清理: APK 合同绑定失败", e)
            false
        }
    }
}
