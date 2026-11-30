package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.LogUtil

/** Verified model observations isolated from UI and transport registration.
 * Reads host DTOs only; original invocation is never replayed. */
internal object NativeMetadataHooks {
    fun installSeries(module:MainHook,classLoader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        // Read stable SaasVideoDetailModel objects rather than guessing an
        // obfuscated uo4.y0.x Runnable which is absent in Hongguo 7.3.5.32.
        // Constructor observation is a fallback; Gson.fromJson captures the
        // fully populated DTO before the host releases its temporary reference.
        try {
            val detailClass = Class.forName(
                "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel",
                false, classLoader)
            var modelHooks = 0
            detailClass.declaredConstructors.forEachIndexed { index, ctor ->
                try {
                    if(!audit.observers.observeAfter(module,ctor,"xhMediaSeriesModelCtor_$index") { chain,result ->
                            if (enabled()) {
                                try {
                                    FullSeriesMediaInfo.observeDetailModel(chain.thisObject)
                                } catch (_: Throwable) { }
                            }
                        }) return@forEachIndexed
                    modelHooks++
                } catch (e: Throwable) {
                    LogUtil.warn("系统媒体: 原生详情构造 Hook 失败: " +
                        e.javaClass.simpleName)
                }
            }
            // Named setters/getters are bound to the host's actual model,
            // independently of its obfuscated presenter/fragment classes.
            detailClass.declaredMethods.filter {
                it.name in setOf("setEpisodesTitle", "setEpisodesCover",
                    "setSmallEpisodesCover", "setEpisodesId",
                    "getEpisodesTitle", "getEpisodesCover",
                    "getSmallEpisodesCover") 
            }.forEachIndexed { index, method ->
                try {
                    if(!audit.observers.observeAfter(module,method,"xhMediaSeriesModelAccess_$index") { chain,result ->
                            if (enabled()) {
                                try {
                                    FullSeriesMediaInfo.observeDetailModel(chain.thisObject)
                                } catch (_: Throwable) { }
                            }
                        }) return@forEachIndexed
                    modelHooks++
                } catch (_: Throwable) { }
            }
            LogUtil.info("  ✓ system media stable series DTO hooks: $modelHooks")
        } catch (e: Throwable) {
            LogUtil.warn("  system media stable series DTO unavailable: " +
                e.javaClass.simpleName)
        }
        try {
            val gsonClass = Class.forName("com.google.gson.Gson", false, classLoader)
            var installed = 0
            gsonClass.declaredMethods.filter {
                it.name == "fromJson" &&
                    it.returnType != Void.TYPE
            }.forEachIndexed { index, method ->
                try {
                    if(!audit.observers.observeAfter(module,method,"xhMediaSeriesGsonResult_$index") { chain,result ->
                            // Do not inspect JSON, arguments, requests, or
                            // unrelated DTOs. Only the completed series model.
                            if (enabled() &&
                                result?.javaClass?.name ==
                                    "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel") {
                                try {
                                    FullSeriesMediaInfo.observeDetailModel(result)
                                } catch (e: Throwable) {
                                    LogUtil.warn("系统媒体: 系列详情读取失败 " +
                                        e.javaClass.simpleName)
                                }
                            }
                        }) return@forEachIndexed
                    installed++
                } catch (_: Throwable) { }
            }
            LogUtil.info("  ✓ system media series JSON result observers: $installed")
        } catch (e: Throwable) {
            LogUtil.info("  system media Gson series observer unavailable: " +
                e.javaClass.simpleName)
        }

        // 7.3.5.32's details do NOT necessarily pass through Gson.fromJson
        // or public setters: the RPC adapters assemble DTOs and pass completed
        // instances to their consumers. Bind BY ARGUMENT/RETURN TYPE, never
        // by obfuscated method names. Stable consuming classes are validated
        // against the supplied APK; missing classes simply skip independently.
        try {
            val detailType = Class.forName(
                "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel",
                false, classLoader)
            val videoType = Class.forName(
                "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData",
                false, classLoader)
            val nativeConsumers = mutableListOf(
                "com.dragon.read.component.shortvideo.impl.v2.data.SingleSeriesDataCenter",
                "com.dragon.read.component.shortvideo.impl.v2.data.LikeDataCenter",
                "com.dragon.read.component.shortvideo.impl.v2.ShortSeriesSingleFragment",
                "com.dragon.read.component.shortvideo.impl.seriesdetail.BaseSeriesDetailFragment",
                "com.dragon.read.component.shortvideo.impl.seriesdetail.ShortSeriesDetailFragment",
                "com.dragon.read.component.shortvideo.impl.rightview.ShortSeriesRightView",
                "com.dragon.read.component.shortvideo.impl.infoheader.ShortSeriesInfoHeaderView",
                "com.dragon.read.component.shortvideo.impl.NsShortVideoImpl",
                "com.dragon.read.component.shortvideo.data.VideoDetailModelWrapper",
                "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDataWrapper",
                "com.dragon.read.component.shortvideo.impl.videotabranklist.VideoFeedRankListModel",
            )
            val episodeFragment = runCatching { Class.forName(
                "com.dragon.read.component.shortvideo.impl.v2.ShortSeriesSingleFragment",
                false, classLoader) }.getOrNull()
            episodeFragment?.declaredMethods?.map { it.returnType }?.filter {
                NativeMetadataAccess.extendsType(it,
                    "androidx.recyclerview.widget.RecyclerView\$Adapter")
            }?.forEach { type ->
                var owner: Class<*>? = type
                while (owner != null && owner.name.startsWith("com.dragon.read.component.shortvideo.")) {
                    nativeConsumers.add(owner.name)
                    owner = owner.superclass
                }
            }
            var detailBindings = 0
            var videoBindings = 0
            for ((classIndex, className) in nativeConsumers.distinct().withIndex()) {
                val owner = try { Class.forName(className, false, classLoader) }
                    catch (_: Throwable) { continue }
                val members = owner.declaredMethods.toList() +
                    owner.declaredConstructors.toList()
                members.forEachIndexed { index, member ->
                    val params = when (member) {
                        is java.lang.reflect.Method -> member.parameterTypes
                        is java.lang.reflect.Constructor<*> -> member.parameterTypes
                        else -> emptyArray()
                    }
                    val returnsDetail = member is java.lang.reflect.Method &&
                        detailType.isAssignableFrom(member.returnType)
                    val returnsVideo = member is java.lang.reflect.Method &&
                        videoType.isAssignableFrom(member.returnType)
                    val consumesDetail = params.any { detailType.isAssignableFrom(it) }
                    val consumesVideo = params.any { videoType.isAssignableFrom(it) }
                    if (!returnsDetail && !returnsVideo &&
                        !consumesDetail && !consumesVideo) return@forEachIndexed
                    try {
                        if(!audit.observers.observeAfter(module,member,"xhNativeSeriesTyped_${classIndex}_${index}") { chain,result ->
                                if (enabled()) {
                                    try {
                                        if (consumesDetail || consumesVideo) {
                                            for (i in params.indices) {
                                                val arg = chain.getArg(i)
                                                if (detailType.isAssignableFrom(params[i]))
                                                    FullSeriesMediaInfo.observeDetailModel(arg)
                                                if (videoType.isAssignableFrom(params[i]))
                                                    FullSeriesMediaInfo.observeVideoData(arg)
                                            }
                                        }
                                        if (returnsDetail)
                                            FullSeriesMediaInfo.observeDetailModel(result)
                                        if (returnsVideo)
                                            FullSeriesMediaInfo.observeVideoData(result)
                                    } catch (e: Throwable) {
                                        LogUtil.warn("系统媒体: 原生业务 DTO 采集异常 " +
                                            e.javaClass.simpleName)
                                    }
                                }
                        }) return@forEachIndexed
                        if (consumesDetail || returnsDetail) detailBindings++
                        if (consumesVideo || returnsVideo) videoBindings++
                    } catch (_: Throwable) { }
                }
            }
            LogUtil.info("  ✓ system media typed series consumers" +
                " detail=$detailBindings video=$videoBindings" +
                " runtimeMethodNames=discovered")
        } catch (e: Throwable) {
            LogUtil.warn("  system media typed series consumers unavailable: " +
                e.javaClass.simpleName + ": " + e.message)
        }

    }
    fun installEntity(module:MainHook,classLoader:ClassLoader,audit:HookBindingAudit) {
        // Capture the original VideoShop PlayEntity model rather than
        // guessing title/episode from currently visible recommendations.
        // The PlayEntity APIs are present in the user's 7.3.5.32 APK.
        try {
            val entityClass = Class.forName(
                "com.ss.android.videoshop.entity.PlayEntity", false, classLoader)
            val controllerClass = Class.forName(
                "com.ss.android.videoshop.controller.VideoController", false, classLoader)
            var registrations = 0
            for ((index, method) in NativeHookContract.methods(controllerClass,
                    listOf(NativeHookContract.sig("setPlayEntity", "void", NativeHookContract.ENTITY)))
                .withIndex()) {
                if(!audit.observers.observeAfter(module,method,"xhMediaEntityBound_$index") { chain,result ->
                        try { NativePlayEntityInfo.remember(chain.getArg(0)) }
                        catch (e: Throwable) {
                            LogUtil.warn("系统媒体: PlayEntity 关联监听异常: " + e.message)
                        }
                        }) continue
                registrations++
            }
            for ((index, method) in NativeHookContract.methods(entityClass, NativeHookContract.entitySetters)
                .withIndex()) {
                if(!audit.observers.observeAfter(module,method,"xhMediaEntityChanged_$index") { chain,result ->
                        try { NativePlayEntityInfo.remember(chain.thisObject) }
                        catch (_: Throwable) {}
                        }) continue
                registrations++
            }
            LogUtil.info("  ✓ system media original PlayEntity observers: $registrations")
        } catch (e: Throwable) {
            LogUtil.warn("  system media PlayEntity observers unavailable: " + e.message)
        }

    }
    fun installFragment(module:MainHook,classLoader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean) {
        // Passive lifecycle registration supplements the manager tree.
        try {
            val fragment = Class.forName(
                "com.dragon.read.component.shortvideo.impl.v2.ShortSeriesSingleFragment",
                false, classLoader)
            var count = 0
            for ((i, method) in fragment.declaredMethods.filter {
                it.parameterCount == 0 && it.name in setOf("onResume",
                    "onVisible", "onDataRefreshed", "onDestroyView")
            }.withIndex()) {
                if(audit.observers.observeAfter(module,method,"xhMetadataLifecycle_$i") { chain,_ ->
                        if (method.name == "onDestroyView")
                            NativeMetadataAccess.forgetFragment(chain.thisObject)
                        else if (enabled()) {
                            NativeMetadataAccess.observeFragment(chain.thisObject)
                            SystemMediaBridge.onNativeSeriesMetadataAvailable()
                        }
                })count++
            }
            LogUtil.info("系统媒体: 通用 Fragment 生命周期 hooks=$count")
        } catch (e: Throwable) {
            LogUtil.info("系统媒体: Fragment lifecycle unavailable=" + e.javaClass.simpleName)
        }

    }

}
