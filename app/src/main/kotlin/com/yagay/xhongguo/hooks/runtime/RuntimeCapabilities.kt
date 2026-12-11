package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil

/** Exact JVM contracts, checked independently on each installed host version. */
internal object RuntimeCapabilities {
    data class Result(val name: String, val available: Boolean, val evidence: String)

    /** Conservative feature-level evidence: missing one optional route does not disable a feature. */
    fun featureEvidence(results: List<Result>, universal: Boolean, comment: Boolean, oled: Boolean,
        qualityHooks: Int, speedHook: Boolean, swipeHook: Boolean, downloadHooks: Int,
        transportHooks: Int, longPressHooks: Int, touchHook: Boolean, resumeHook: Boolean,
        audit: HookBindingAudit): Map<String, com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence> {
        val ready = com.yagay.xhongguo.FeatureAvailabilityPolicy.State.READY
        val partial = com.yagay.xhongguo.FeatureAvailabilityPolicy.State.PARTIAL
        val unsupported = com.yagay.xhongguo.FeatureAvailabilityPolicy.State.UNSUPPORTED
        fun evidence(state: com.yagay.xhongguo.FeatureAvailabilityPolicy.State, reason: String) =
            com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence(state, reason)
        fun has(name: String) = results.any { it.name == name && it.available }
        fun binding(ok: Boolean, reason: String) = evidence(if (ok) ready else unsupported, reason)
        val unknown = com.yagay.xhongguo.FeatureAvailabilityPolicy.State.UNKNOWN
        val all = com.yagay.xhongguo.FeatureAvailabilityRegistry.features.associateWith {
            evidence(unknown, "尚无该功能专属注册证据")
        }.toMutableMap()
        val viewHooks = viewObservationCount(audit)
        val shoppingHooks = audit.count("shoppingStartActivity") + audit.count("shoppingStartForResult") +
            audit.count("shoppingTabPerformClick") + audit.count("shoppingTabCallOnClick")
        val feedHooks = FeedAdCleaner.auditIds.sumOf(audit::count)
        val liveHooks = LiveFeedCleaner.auditIds.sumOf(audit::count)
        val adHooks = listOf("gb", "pd", "rp", "pauseAdEntry",
            "adPauseEligibilityBlocked", "adPauseEnabledBlocked", "adCoinBoxBlocked",
            "adPauseRequestGateBlocked", "adPauseRequestScopedGate", "adPauseShowBlocked", "adEndPresentationBlocked",
            "adIconEventBlocked", "adEndEventBlocked", "adMotionEligibilityBlocked",
            "adMotionEnabledBlocked", "adStoryEligibilityBlocked", "adStoryInsertBlocked",
            "adIcon", "adEnd").sumOf(audit::count) + feedHooks + liveHooks
        all["top_zone"] = evidence(if (touchHook) partial else unknown, "Activity 触摸 Hook=$touchHook；实际手势拦截待验证")
        all["status_bar"] = evidence(if (resumeHook) partial else unknown, "Activity 恢复 Hook=$resumeHook；Window 状态需实测")
        all["nav_bar_off"] = evidence(if(resumeHook)partial else unknown, "仅手势导航适用；Activity 恢复 Hook=$resumeHook")
        all["video_longpress_settings"] = evidence(if (longPressHooks > 0) partial else unknown,
            "原生菜单 Hook=$longPressHooks；实际入口与点击需验证")
        for (key in listOf("control_hide", "player_bar", "progress_off"))
            all[key] = evidence(if(viewHooks>0)partial else unknown, "界面观察 Hook=$viewHooks；依赖当前页面及控件结构")
        all["restore_controls_pause"] = evidence(if(transportHooks>0 && viewHooks>0)partial else unknown, "原生播放 Hook=$transportHooks；依赖控件隐藏选项")
        all["disable_shopping_mall"] = evidence(if(shoppingHooks>0 || viewHooks>0)partial else unknown, "入口观察 Hook=$shoppingHooks；界面识别需实测")
        val menu=audit.count("video-menu-cleaner")
        all["video_longpress_settings"]=evidence(if(longPressHooks>0)partial else unknown,
            "长按菜单合同="+menu+"；设置入口仍需原生点击验证")
        all[com.yagay.xhongguo.VideoGesturePolicy.MENU]=evidence(if(longPressHooks>0)partial else unknown,"原生菜单合同="+menu+"；控件临时显示入口及点击需验证")
        val nativeDrawer = audit.count("mine-native-drawer")
        all["hide_mine_drawer"] = evidence(if (nativeDrawer > 0 || viewHooks>0) partial else unknown, "原生菜单列表 Hook=$nativeDrawer；模型匹配及界面兜底=$viewHooks")
        all["hide_mine_shortcuts"] = mineShortcutEvidence(audit)
        val vipHooks = listOf("vipIsVip", "vipAny", "vipRead", "vipSeries", "vipSubType", "vipNoAd", "vipNoAdS", "nsVip", "comicVip", "nvVip", "nvSpec", "nvCenter").sumOf(audit::count)
        all["vip_unlock"] = evidence(if (vipHooks > 0) partial else unknown, "main 历史接口 Hook=$vipHooks；实际客户端效果待验证")
        all["hide_all_ads"] = evidence(if(adHooks>0)partial else unknown, "广告相关 Hook=$adHooks；Feed=$feedHooks/4；直播=$liveHooks/4；注册不等于实际拦截")
        all["notification_menu"] = evidence(partial, "依赖目标通知权限及快捷菜单初始化")
        all["official_playback_probe"] = evidence(partial, "独立诊断入口；按需启用，不以零请求判定失效")
        all["audio_call_pause"] = evidence(partial, "通话模式监听按设置注册；需要实际通话验证")
        all["audio_focus_pause"] = evidence(if(audit.portResult("startup:audio-focus")?.state==HookPortResult.State.REGISTERED)partial else unknown, "焦点注册="+audit.portResult("startup:audio-focus")?.state+"；依赖实际音频焦点回调和播放会话")
        for(key in com.yagay.xhongguo.VideoGesturePolicy.keys)all[key] = if (comment) evidence(partial, "原生视频双击 Hook 已注册；独立方向及动作需验证") else evidence(unknown, "等待原生视频双击动态合同检测")
        all["oled_protect"] = evidence(if(oled)ready else unknown, if (oled) "亮度 Hook 已注册" else "亮度 Hook 尚未绑定")
        all["pull_refresh"] = evidence(if (swipeHook) partial else unknown, "刷新手势 Hook=$swipeHook；原生判定="+audit.count(NativeFeedRefresh.ROUTE)+"；效果待验证")
        if (universal) {
            all["max_quality"] = evidence(if(qualityHooks>0 || audit.count("quality-native-play")>0)partial else unknown,
                "SDK模型 Hook=$qualityHooks；原生选择="+audit.count("quality-native-play")+"；控制器="+audit.count("quality-controller-model")+"；实际画质待验证")
            all["default_speed"] = evidence(if (speedHook) partial else unknown,
                "倍速 Hook 注册=$speedHook；原生入口="+audit.count("defaultSpeedNativeWrapper")+"；实际倍速待验证")
        }
        all[com.yagay.xhongguo.SettingsKeys.DOWNLOAD_MAX_QUALITY] = evidence(
            if(audit.count("native-download-quality")>0)partial else unknown,
            "原生下载选择 Hook="+audit.count("native-download-quality")+"；实际下载画质待验证")
        all["download_limit_unlimit"] = evidence(if(downloadHooks>0)partial else unknown,
            "AB 配置 Hook="+audit.count("downloadLimitAB")+"；原生配置工厂="+audit.count(NativeDownloadConfig.ROUTE)+"；下载进程实际效果待验证")
        all["native_swipe_delayed_release"]=evidence(
            if(audit.count("xh_swipe_native_reset")>0 && audit.count("xh_swipe_release_config")>0)partial else unknown,
            "原生延迟释放合同；实际 CUSTOM_DELAY 和待释放队列需运行验证")
        all["system_media_playback"]=evidence(if(transportHooks==NativeHookContract.engineTransport.size &&
            audit.count("native-state-confirmation")==NativeHookContract.controllerState.size)partial else unknown,
            "原生 transport Hook=$transportHooks/${NativeHookContract.engineTransport.size}；状态确认="+audit.count("native-state-confirmation"))
        val adRoutes=mapOf(
            "ad_hide_feed" to FeedAdCleaner.auditIds.toList(),"ad_hide_live_feed" to LiveFeedCleaner.auditIds.toList(),
            "ad_hide_story" to listOf("adStoryEligibilityBlocked","adStoryInsertBlocked"),
            "ad_hide_pause" to listOf("adPauseEligibilityBlocked","adPauseEnabledBlocked","adPauseShowBlocked","adPauseRequestScopedGate","adPauseRequestGateBlocked"),
            "ad_hide_end" to listOf("adEnd","adEndPresentationBlocked","adEndEventBlocked"),
            "ad_hide_icon" to listOf("adIcon","adIconEventBlocked"),
            "ad_hide_motion" to listOf("adMotionEligibilityBlocked","adMotionEnabledBlocked"),
            "ad_hide_coin" to listOf("gb","adCoinBoxBlocked"),"ad_hide_pendant" to listOf("pd"),
            "ad_hide_red_packet" to listOf("rp"))
        for((key,routes) in adRoutes) {
            val bound=routes.count { audit.count(it)>0 }
            all[key]=evidence(if(bound>0)partial else unknown,"广告原生入口=$bound/${routes.size}；仅注册证据")
        }
        all.putAll(presentationEvidence(audit::count))
        all["audio_external_pause"] = evidence(partial, "需要系统框架作用域及有效音频快照")
        return all
    }

    private fun viewObservationCount(audit: HookBindingAudit): Int =
        audit.count("sv") + audit.count("av") + audit.count("inf") + audit.count("native-recycler-bind")

    fun mineShortcutEvidence(audit: HookBindingAudit): com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence {
        val native = audit.count("mine-native-shortcuts")
        val views = viewObservationCount(audit)
        return com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence(
            if(native>0 || views>0)com.yagay.xhongguo.FeatureAvailabilityPolicy.State.PARTIAL else com.yagay.xhongguo.FeatureAvailabilityPolicy.State.UNKNOWN,
            "原生快捷入口合同注册=$native；界面兜底=$views；实际隐藏待验证"
        )
    }

    fun presentationEvidence(count:(String)->Int):Map<String,com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence> {
        val hostObservation=count("dynamic-native-host-observe")+count("dynamic-normal-host-observe")
        val lifecycle=count("continuity-wrapper-pause")+count("continuity-dynamic-wrapper-pause")
        val transfer=count("unified-native-host-observe")+count("unified-native-host-modern")
        fun evidence(count:Int,reason:String)=com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence(
            if(count>0)com.yagay.xhongguo.FeatureAvailabilityPolicy.State.PARTIAL
            else com.yagay.xhongguo.FeatureAvailabilityPolicy.State.UNKNOWN,reason)
        return mapOf(
            "in_app_continuous_playback" to evidence(lifecycle,"生命周期绑定=$lifecycle；动态宿主观察=$hostObservation；实际播放待验证"),
            "in_app_mini_player" to evidence(transfer,"原生宿主迁移绑定=$transfer；动态观察=$hostObservation；实际画面待验证"),
        )
    }

    fun inspect(loader: ClassLoader, packageName: String, version: String?): List<Result> {
        val c = NativeHookContract
        fun type(name: String) = c.load(loader, name)
        fun method(name: String, sig: NativeHookContract.Signature) = c.has(type(name), sig)
        fun m(owner: String, name: String, result: String, vararg args: String) =
            method(owner, c.sig(name, result, *args))
        val engine = type(c.ENGINE)
        val ctx = type(c.CONTEXT)
        val controller = type(c.CONTROLLER)
        val detail = type(c.DETAIL)
        val data = type(c.VIDEO)
        val result = listOf(
            Result("Android framework UI/lifecycle", true, "Activity, View, Window, Resources"),
            Result("Dynamic native host shape", NativeHostContractResolver.resolve(loader)!=null,
                "PlayerHandlerExt wrapper interface, existing engine/host/holder fields and bind signature; observation only"),
            Result("Native transport", c.engineTransport.all { c.has(engine, it) },
                "TTVideoEngine play/start/pause/stop/release/releaseAsync ()V"),
            Result("VideoShop playback and background", c.has(ctx,
                c.sig("getVideoContext", c.CONTEXT, "android.content.Context", static = true)) &&
                m(c.CONTEXT, "isPlaying", "boolean") && m(c.CONTEXT, "pause", "void"),
                "VideoContext#getVideoContext/isPlaying/pause"),
            Result("VideoShop play entity", m(c.CONTEXT, "getPlayEntity", c.ENTITY) &&
                m(c.ENTITY, "getVideoId", "java.lang.String"), "VideoContext#getPlayEntity / PlayEntity#getVideoId"),
            Result("VideoShop event controller", c.contextEvents.take(3).all { c.has(ctx, it) },
                "VideoContext verified playback callbacks"),
            Result("Native playback confirmation", c.controllerState.all { c.has(controller, it) },
                "VideoController#onPlaybackStateChanged(TTVideoEngine,int)/onRenderStart(TTVideoEngine)"),
            Result("TTVideoEngine timeline", PlaybackSdkContract.hasTimeline(engine), "PlaybackSdkContract duration/position"),
            Result("TTVideoEngine video identity", m(c.ENGINE, "getVideoID", "java.lang.String") &&
                m(c.ENGINE, "getPlaybackState", "int"), "TTVideoEngine#getVideoID/getPlaybackState"),
            Result("Native playback resolution", PlaybackSdkContract.quality(engine)!=null,
                "PlaybackSdkContract IVideoModel#getSupportResolutions / configResolution"),
            Result("Native speed control", m(c.PARAMS, "setSpeed", c.PARAMS, "float") &&
                m(c.ENGINE, "setPlaybackParams", "void", c.PARAMS), "PlaybackParams#setSpeed / TTVideoEngine#setPlaybackParams"),
            Result("Full-series current episode", type(c.SERIES) != null &&
                m(c.FRAGMENT, "getCurrentPosition", "int") && m(c.FRAGMENT, "getDataList", "java.util.List"),
                "ShortSeriesSingleFragment#getCurrentPosition/getDataList"),
            Result("Official series title/poster", listOf("episodesId", "episodesTitle", "episodesCover").all {
                c.hasField(detail, it, "java.lang.String")
            } && listOf("vid", "seriesName", "cover").all { c.hasField(data, it, "java.lang.String") },
                "SaasVideoDetailModel / SaasVideoData exact field types"),
            Result("Settings screen", listOf("SettingsActivity", "KmpSettingsActivity").any {
                m("com.dragon.read.component.biz.impl.mine.settings.$it", "onCreate", "void", "android.os.Bundle")
            }, "native SettingsActivity/KmpSettingsActivity"),
            Result("Recycler item binding", c.methods(type(c.HOLDER), c.recyclerBind).isNotEmpty(),
                "AbsRecyclerViewHolder verified onBind overloads"),
            Result("Bottom navigation", m(c.BOTTOM, "setBottomTabBackground", "void", "int"),
                "BottomTabFrameLayout#setBottomTabBackground(int)"),
            Result("Download limit config", method("com.dragon.read.base.ssconfig.SsConfigMgr",
                c.sig("getABValueJson", "java.lang.String", "java.lang.String", "java.lang.String", static = true)),
                "SsConfigMgr#getABValueJson exact two-string overload")
        )
        LogUtil.info("通用能力识别: package=$packageName version=" + (version ?: "未知") +
            " verified=" + result.count { it.available } + "/" + result.size +
            " referenceAPK=" + c.APK_VERSION)
        result.forEach { LogUtil.info("通用能力: " + it.name + "=" +
            (if (it.available) "签名匹配（待运行验证）" else "接口未发现") + " | " + it.evidence) }
        return result
    }
}
