package com.yagay.xhongguo
import com.yagay.xhongguo.ui.SettingsSchema

/** Stable settings IDs are persisted keys; route IDs are semantic, not obfuscated names. */
internal object FeatureTraceCatalog {
    data class Feature(val id:String,val title:String,val category:String,val parents:List<String>,val defaults:Map<String,Any>,val contract:String)
    fun contract(key:String):String=when {
        key==SettingsKeys.BLOCK_HOST_HOTFIX->"host.reparo.v1"
        key==OfficialSettingsCleanupPolicy.MASTER || OfficialSettingsCleanupPolicy.isDynamic(key)->"mine.native.settings.v1"
        key in com.yagay.xhongguo.hooks.NativeBottomTabCleaner.keys->"home.native.bottom.v1"
        key in com.yagay.xhongguo.hooks.NativeHomeHeaderCleaner.keys->"home.native.header.v1"
        key in com.yagay.xhongguo.hooks.HomeTopTabPolicy.keys || HomeCategoryPolicy.isDynamic(key)->"home.native.pager.v2"
        key in VideoFillPolicy.keys->"player.native.geometry.v1"
        PlayerControlPolicy.options.any { it.key==key && it.item==PlayerControlPolicy.Item.GUIDE_BUBBLES }->"player.guide.presentation.v1"
        key in PlayerControlPolicy.keys || key==PlayerControlPolicy.MASTER || key==PlayerControlPolicy.NAVIGATION_MASTER->"player.control.v2"
        key in VideoMenuPolicy.keys || VideoMenuPolicy.isDynamic(key) || key==VideoMenuPolicy.MASTER->"menu.more.model.v2"
        key=="video_longpress_settings"->"menu.more.entry.v1"
        key in DanmakuMenuPolicy.keys->"menu.danmaku.popup.v2"
        key.startsWith("timeline_")->"player.timeline.native.v4"
        key=="series_current_episode_label"->"player.episode.identity.v2"
        key in MineMenuPolicy.drawer.keys || key=="hide_mine_drawer"->"mine.sidebar.enum.v1"
        key in MineMenuPolicy.shortcuts.keys || key=="hide_mine_shortcuts"->"mine.shortcut.model.v1"
        key in AdCleanupPolicy.keys || key==AdCleanupPolicy.MASTER->"ad.native.gate.v1"
        key in VideoGesturePolicy.keys || key in VideoGesturePolicy.legacyKeys->"gesture.doubletap.dex.v2"
        key in setOf("system_media_playback","in_app_continuous_playback","in_app_mini_player","in_app_audio_bar","app_playback_mode","mini_window_ratio")->"player.host.session.v2"
        key in setOf(SettingsKeys.MAX_QUALITY,SettingsKeys.QUALITY_BALANCED,SettingsKeys.QUALITY_SMOOTH)->"player.stream.v4"
        key==SettingsKeys.DOWNLOAD_MAX_QUALITY->"download.native.quality.v1"
        key=="native_swipe_delayed_release"->"player.swipe.native.v1"
        key=="oled_protect"->"display.oled.actions.v1"
        key in setOf("default_speed","default_speed_value",PlaybackSpeedPolicy.LOCK,PlaybackSpeedPolicy.EXPERIMENTAL)->"player.sdk.v1"
        key.startsWith("audio_")->"audio.session.v1"
        key in FeatureAvailabilityPolicy.local->"local.settings.v1"
        else->"feature."+key
    }
    fun features():List<Feature> {
        val items=SettingsSchema.items
        val defaults=items.flatMap { SettingsSchema.defaults(it).entries }.associate { it.key to it.value }
        val byKey=items.associateBy { it.key }
        return (byKey.keys+SettingsRegistry.allKeys).sorted().map { key->
            val item=byKey[key]
            val descriptor=SettingsRegistry.descriptor(key,true)
            val definition=descriptor?.catalog ?: SettingsCatalog.definition(key)
            val values=if(item!=null)SettingsSchema.defaults(item) else mapOf(key to
                (defaults[key] ?: descriptor?.defaultValue ?: "unknown_default"))
            Feature(key,item?.title?:key,definition.page.title,definition.parentKeys,values,contract(key))
        }
    }
    fun routeFeatures(route:String):Set<String> = when {
        route in setOf("host-reparo-init","host-reparo-local","host-reparo-remote")->setOf(SettingsKeys.BLOCK_HOST_HOTFIX)
        route.startsWith("player-guide-")->PlayerControlPolicy.options.filter { it.item==PlayerControlPolicy.Item.GUIDE_BUBBLES }.map { it.key }.toSet()
        route.startsWith("startup:")->when(route.substringAfter(':')) {
            "quality"->setOf(SettingsKeys.MAX_QUALITY)
            "speed"->setOf("default_speed","default_speed_value",PlaybackSpeedPolicy.LOCK)
            "system-bars"->setOf("status_bar","nav_bar_off")
            "navigation"->setOf("top_zone","pull_refresh",PlayerControlPolicy.NAVIGATION_MASTER)
            "view-hooks"->PlayerControlPolicy.keys+MineMenuPolicy.drawer.keys+MineMenuPolicy.shortcuts.keys
            "audio-focus"->setOf("audio_focus_pause")
            "runtime-config-bootstrap"->setOf("master_on")
            else->if(route.startsWith("startup:native-install:"))routeFeatures(route.removePrefix("startup:")) else emptySet()
        }
        route.startsWith("native-install:")->when(route.substringAfter(':')) {
            "host-observe","render-host","normal-observe","series-page","page-mini","series-mini","surface-contract"->setOf("in_app_mini_player","in_app_continuous_playback","in_app_audio_bar")
            "feed-entry","continuity","main-drawer","continuity-visibility"->setOf("in_app_continuous_playback")
            "timeline"->setOf("timeline_enabled")
            "metadata"->setOf("system_media_playback")
            "right-controls","product-hotspots"->PlayerControlPolicy.keys+PlayerControlPolicy.MASTER+PlayerControlPolicy.NAVIGATION_MASTER
            "mine"->MineMenuPolicy.drawer.keys+MineMenuPolicy.shortcuts.keys+setOf("hide_mine_drawer","hide_mine_shortcuts")
            "danmaku"->DanmakuMenuPolicy.keys
            "video-menu"->VideoMenuPolicy.keys+VideoMenuPolicy.discovered.keys+setOf(VideoMenuPolicy.MASTER,"video_longpress_settings")
            else->emptySet()
        }
        route.startsWith("runtime-settings:")->runCatching {
            val feature=com.yagay.xhongguo.hooks.RuntimeSettingsDelta.Feature.valueOf(route.substringAfter(':'))
            SettingsRegistry.allKeys.filterTo(linkedSetOf()) { feature.affected(it) }
        }.getOrDefault(emptySet())
        route.startsWith("runtime-reconcile:")->runCatching {
            val group=com.yagay.xhongguo.hooks.RuntimeSettingsDelta.Group.valueOf(route.substringAfter(':'))
            SettingsRegistry.allKeys.filterTo(linkedSetOf()) {
                group in com.yagay.xhongguo.hooks.RuntimeSettingsDelta.groups(setOf(it))
            }
        }.getOrDefault(emptySet())
        route.startsWith("playback-config:")->setOf("system_media_playback","in_app_continuous_playback","in_app_mini_player","in_app_audio_bar")
        route.startsWith("systemMedia") || route.startsWith("native-transport") || route=="native-state-confirmation"->setOf("system_media_playback")
        route=="dex-contract:videoshop-engine-read" || route.startsWith("videoshop-") -> setOf("system_media_playback","in_app_continuous_playback","in_app_mini_player")
        route.startsWith("maxQuality") || route.startsWith("quality-") || route.startsWith("qualityNative") || route=="maxResolutionForce"->setOf(SettingsKeys.MAX_QUALITY)
        route.startsWith("xh_swipe_") || route=="nativeSwipeDelayApplied"->setOf("native_swipe_delayed_release")
        route.startsWith("defaultSpeed") || route=="universalPlaybackParamsSpeed"->setOf("default_speed","default_speed_value",PlaybackSpeedPolicy.LOCK,PlaybackSpeedPolicy.EXPERIMENTAL)
        route.startsWith("seriesMini") || route.startsWith("seriesNativeExit") || route.startsWith("native-mini-frame") ||
            route.startsWith("series-mini-host-") || route.startsWith("mini-extra-") || route=="dex-contract:extra-surface-output" || route=="render-measure-native"->setOf("in_app_mini_player")
        route=="dex-contract:surface-flag" || route=="continuity-surface-contract"->setOf("in_app_continuous_playback","in_app_mini_player")
        route=="dex-contract:radio-mode"->setOf("in_app_continuous_playback","in_app_mini_player")
        route in setOf("dex-contract:main-drawer","dex-contract:feed-continuity")->setOf("in_app_continuous_playback","in_app_mini_player")
        route in setOf("native-tab-switch","dex-contract:native-tab-switch","dex-publish:native-tab-switch")->setOf("in_app_continuous_playback","in_app_mini_player")
        route in setOf("native-episode-queue","dex-contract:native-episode-queue")->setOf("system_media_playback","series_current_episode_label","in_app_audio_bar")
        route=="dex-contract:renderer-modes"->setOf("in_app_mini_player","mini_window_ratio")
        route in setOf("native-series-page-listener","dynamic-normal-host-observe")->setOf("in_app_continuous_playback","in_app_mini_player")
        route.startsWith("continuity") || route.startsWith("inAppContinuity")->setOf("in_app_continuous_playback")
        route.startsWith("audioExternalResume")->setOf("audio_external_auto_resume")
        route=="audioFocusInterruption"->setOf("audio_focus_pause")
        route.startsWith("audio")->setOf("audio_external_pause","audio_call_pause","audio_focus_pause")
        route=="ui-scan-shopping"->setOf("disable_shopping_mall")
        route=="ui-scan-roots"->MineMenuPolicy.drawer.keys+MineMenuPolicy.shortcuts.keys+setOf("hide_mine_drawer","hide_mine_shortcuts","ad_hide_mine")
        route=="ui-scan-pause-restore"->setOf(SettingsKeys.LEGACY_CLEAR_SCREEN,SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR,SettingsKeys.LEGACY_HIDE_PROGRESS,"restore_controls_pause")
        route in setOf("legacy-holder-state-capture","legacy-holder-bind-capture")->setOf("restore_controls_pause","default_speed","default_speed_value")
        route=="ui-scan-visibility" || route=="ui-scan-release-claims"->setOf(SettingsKeys.LEGACY_CLEAR_SCREEN,SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR,SettingsKeys.LEGACY_HIDE_PROGRESS,"pull_refresh","restore_controls_pause")
        route=="ui-scan-independent-controls"->PlayerControlPolicy.keys+PlayerControlPolicy.MASTER+PlayerControlPolicy.NAVIGATION_MASTER
        route in setOf("ui-scan-series-masks","ui-scan-home-masks","ui-scan-bottom-navigation","ui-scan-viewport")->setOf(SettingsKeys.LEGACY_CLEAR_SCREEN)
        route.startsWith("shopping")->setOf("disable_shopping_mall")
        route=="progressHide"->setOf(SettingsKeys.LEGACY_HIDE_PROGRESS)
        route=="refreshAccessoryHide"->setOf("pull_refresh")
        route in setOf("oledBrightBlock","dex-contract:native-oled-actions","dex-publish:oled","oled-action-filter")->setOf("oled_protect")
        route in setOf("topBlock","touch-dispatch")->setOf("top_zone")
        route in setOf("toolbarBlock","btmBlock","pb","gt7c","legacy-toolbar-toolbarBlock","legacy-toolbar-btmBlock")->setOf(SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR)
        route in setOf("pt","ctS","legacy-toolbar-topBlock","legacy-toolbar-top-show-registration")->setOf(SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR,"top_zone")
        route in setOf("shortMask","cnHomeMask","legacy-native-clean-args","home-mask-native-args","home-mask-native-after")->setOf(SettingsKeys.LEGACY_CLEAR_SCREEN)
        route.startsWith("shortNativeClean") || route.startsWith("homeNativeClean") || route.startsWith("shortMaskDirect")->setOf(SettingsKeys.LEGACY_CLEAR_SCREEN)
        route=="native-download-quality" || route.startsWith("xh_download_quality_")->setOf(SettingsKeys.DOWNLOAD_MAX_QUALITY)
        route.startsWith("downloadLimit") || route=="download-config-model" || route=="dex-contract:download-config-model"->setOf("download_limit_unlimit")
        route.startsWith("videoLongPress") || route.startsWith("nativeVideoMenuSettings")->setOf("video_longpress_settings")
        route.startsWith("liveRaw") || route.startsWith("liveFeed") || route.startsWith("liveFirstData") ||
            route.startsWith("liveMoreData") || route.startsWith("liveRefreshData") ||
            route in setOf("dex-contract:live-feed","dex-contract:live-raw")->setOf("ad_hide_live_feed")
        route.startsWith("mineAd")->setOf("ad_hide_mine")
        route=="mineNativeDrawerFiltered"->setOf("hide_mine_drawer")
        route.startsWith("mineShortcut") || route=="mineNativeShortcutFiltered"->setOf("hide_mine_shortcuts")
        route=="video-menu-cleaner" || route=="video-menu-model"->VideoMenuPolicy.keys+VideoMenuPolicy.discovered.keys+VideoMenuPolicy.MASTER
        route.startsWith("video-menu-settings")->setOf("video_longpress_settings")
        route.startsWith("danmaku-click-menu") || route=="danmaku-menu-actions"->DanmakuMenuPolicy.keys
        route.startsWith("timeline.") || route=="timeline-render" || route=="timelineInlineAttached"->setOf("timeline_enabled","timeline_home","timeline_series")
        route in setOf("native-timeline-track","dex-contract:native-timeline-track","dex-publish:native-timeline")->setOf("timeline_enabled","timeline_home","timeline_series",SettingsKeys.LEGACY_HIDE_PROGRESS)
        route in setOf("series-episode-label","native-catalog-episode","dex-contract:native-catalog-episode","native-catalog-frame","native-catalog-handler","dex-contract:native-catalog-frame","dex-contract:native-catalog-handler")->setOf("series_current_episode_label")
        route=="runtime-config-bootstrap" || route=="startup:runtime-config-bootstrap"->setOf("master_on")
        route=="double-tap-comment-dialog"->VideoGesturePolicy.keys
        route=="landscape-orientation"->setOf("landscape_reverse_rotation")
        route=="native-video-fill" || route=="native-install:video-fill"->VideoFillPolicy.keys
        route in setOf("native-home-top-tabs","native-home-pager-filter")->HomeCategoryPolicy.keys+HomeCategoryPolicy.discovered.keys
        route.startsWith("native-bottom-tab")->com.yagay.xhongguo.hooks.NativeBottomTabCleaner.keys
        route.startsWith("native-home-header")->com.yagay.xhongguo.hooks.NativeHomeHeaderCleaner.keys
        route.startsWith("native-mine-badge")->setOf("player_control_home_red_dot")
        route.startsWith("video-double-tap") || route=="videoDoubleTapConsumed"->VideoGesturePolicy.keys
        route.contains("official-settings-cleanup")->setOf(OfficialSettingsCleanupPolicy.MASTER)+OfficialSettingsCleanupPolicy.discovered.keys
        route.startsWith("mine-native-drawer")->setOf("hide_mine_drawer")+MineMenuPolicy.drawer.keys
        route.startsWith("mine-native-shortcuts") || route=="dex-contract:mine-shortcuts"->setOf("hide_mine_shortcuts")+MineMenuPolicy.shortcuts.keys
        route.startsWith("adPause")->setOf("ad_hide_pause")
        route.startsWith("adBottomCommercePromo") || route=="dex-contract:bottom-commerce-promo" ||
            route in setOf("ad:bottom-commerce-promo","ad:bottom-commerce-coupon","dex-contract:bottom-commerce-coupon",
                "dex-contract:bottom-commerce-native-render","dex-contract:bottom-commerce-kmp-render",
                "ad:adBottomCommercePromoNativeRender","ad:adBottomCommercePromoKmpRender")->setOf("ad_hide_bottom_commerce_promo")
        route.startsWith("adPendantCouponTip") || route in setOf("ad:pendant-coupon-tip","dex-contract:pendant-coupon-tip")->setOf("ad_hide_pendant_coupon")
        route.startsWith("adMineActivityCarousel") || route in setOf("ad:mine-activity-carousel","dex-contract:mine-activity-carousel")->setOf("ad_hide_mine_carousel")
        route.startsWith("adFeed")->setOf("ad_hide_feed")
        route.startsWith("adMotion")->setOf("ad_hide_motion")
        route.startsWith("adStory")->setOf("ad_hide_story")
        route.startsWith("adEnd")->setOf("ad_hide_end")
        route.startsWith("adIcon")->setOf("ad_hide_icon")
        route=="ad-layer-visibility-evidence"->setOf("ad_hide_end","ad_hide_icon")
        route.startsWith("adCoin")->setOf("ad_hide_coin")
        route.startsWith("adRedPacket") || route.startsWith("ad-red-packet") || route=="rp"->setOf("ad_hide_red_packet")
        route.startsWith("dynamic-native-host")->setOf("in_app_continuous_playback","in_app_mini_player","system_media_playback")
        route=="native-series-mini-contract" || route=="dex-contract:series-exit"->setOf("in_app_mini_player","in_app_continuous_playback")
        route.startsWith("unified-native-host") || route.startsWith("native-series-mini")->setOf("in_app_mini_player")
        route=="native-series-page-contract" || route=="dex-contract:series-page"->setOf("in_app_mini_player","in_app_continuous_playback")
        route=="media-native-render-model"->setOf("system_media_playback","in_app_audio_bar")
        route.startsWith("right-control-manager") || route=="player-control-scan"->(PlayerControlPolicy.keys-com.yagay.xhongguo.hooks.HomeTopTabPolicy.keys-"player_control_home_red_dot")+PlayerControlPolicy.MASTER+PlayerControlPolicy.NAVIGATION_MASTER
        else->if(route in ModuleSettingsStore.BOOLEANS || route in ModuleSettingsStore.INTS || route in ModuleSettingsStore.FLOATS)setOf(route) else emptySet()
    }
    val appliedCounters=setOf("maxQualityVerified","shoppingTabHide",
        "shoppingActivityBlocked","shoppingActivityIntentBlocked","progressHide","oledBrightBlock",
        "systemMediaNotificationPosted","systemMediaArtworkApplied","systemMediaEpisodeConfirmed",
        "audioExternalResumeConfirmed","seriesMiniHostAttached","seriesMiniNativeTransfer")
    val failedCounters=setOf("systemMediaTimelineReadFailed","systemMediaSeekFailed","systemMediaNotificationFailed",
        "systemMediaEpisodeDispatchFailed","systemMediaEpisodeUnconfirmed","systemMediaControlUnavailable",
        "systemMediaEpisodeNavigatorUnavailable","systemMediaContextMissing")
    fun counterStage(id:String)=when {
        id in appliedCounters->FeatureTrace.Stage.APPLIED
        id in failedCounters->FeatureTrace.Stage.BLOCKED
        else->FeatureTrace.Stage.OBSERVED
    }
    fun anchors(contract:String):List<String> = when(contract) {
        "player.stream.v4"->listOf("VideoModel","VideoInfo","getSupportResolutions","native play/preload","file hash + geometry","SDK actual resolution")
        "player.swipe.native.v1"->listOf("ShortPlayerDelayReleaseV733","PlayerHandlerExt","CUSTOM_DELAY","pending native release queue")
        "player.control.v2"->listOf("ShortSeriesRightView","CommonTitleBar","ShortSeriesInfoBottomView","SeriesHotCommentView","KmpShortSeriesCatalogView","PugcMainInfoView","AvatarComposeComponent and PugcSubscribeView in the native right root","native view type / ancestor / semantic role")
        "menu.more.model.v2"->listOf("MorePanelScreenKt","MoreItemKey","five List fields + metadata","13/14 constructor roles")
        "menu.more.entry.v1"->listOf("MoreItemKey","MorePanelSlot","MorePanelItemTone","external action and event constructors",
            "Compose bitmap interface and native row signature")
        "menu.danmaku.popup.v2"->listOf("DanmakuActionId","ActionPanelBiz","show skipped, pause slot held by others","showHover, id=","shared state constructor")
        "player.timeline.native.v4"->listOf("SSSeekBarFixed","SSSeekBar","SeriesProhibitVerticalScrollSeekBar","ExpandSeekBarDragFrameLayout","TTVideoEngine duration/position","getProgressLength","onMeasure(int,int)","onDraw(Canvas)","native touch/padding contract","local track reservation","native ViewOverlay drawable","bounded lifecycle discovery")
        "player.episode.identity.v2"->listOf("SaasVideoData","SaaSUgcPostData","AlbumDetailModel","vid","vidIndex","active engine identity","native selector label",
            "native adapter positions and video lookup on the attached ViewPager2")
        "player.host.session.v2"->listOf("PlayerHandlerExt","TTVideoEngine","getSurfaceHolder","FrameLayout","existing engine field","native ownership transaction",
            "BottomTabBarItemType selection, BottomTabBarLayout button, FragmentTransaction hide/show/commit")
        "home.native.bottom.v1"->listOf("BottomTabBarLayout#getTabButtonList","BottomTabBarItemType","native button getView","onMeasure before native layout")
        "home.native.header.v1"->listOf("SeriesMallFragment onCreateContent","ScaleImageView side drawer","SearchWordDisplayView","native compact search tint delegate")
        "gesture.doubletap.dex.v2"->listOf("onDoubleTap(android.view.MotionEvent):boolean","onDoubleTapEvent(android.view.MotionEvent):boolean","VideoGestureDetectLayout","GestureDetector listener registration (observe only)","CenterAnimationResConfigsWrap")
        "mine.sidebar.enum.v1"->listOf("MineSidebarController","MyTabCellType")
        "mine.shortcut.model.v1"->listOf("JgZoneItemId","MineForegroundTone","MineAnchoredPromptDismissReason",
            "Compose capture, presentation copy fields and shortcut dispatch branches")
        "ad.native.gate.v1"->listOf("FeedDrawAdManager","canShowPauseAd","canShowMotionComicPatchAd","canInsertInCurrentScene",
            "AdIconLayer","AdVideoEndLayer","onCreateView(Context, LayoutInflater)","returned Pair view identity",
            "VideoLiveModel","VideoTabSingleLiveModel","typed live conversion and feed callbacks")
        "player.sdk.v1"->listOf("TTVideoEngine","IVideoModel","getSupportResolutions","configResolution")
        "display.oled.actions.v1"->listOf("ApplyBrightnessAction","typed action list branch","Window attributes screenBrightness")
        "audio.session.v1"->listOf("AudioManager","audio focus","confirmed playback session")
        else->emptyList()
    }
}
