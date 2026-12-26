package com.yagay.xhongguo.hooks

/** A role's complete scan and live signature validation are independent of
 * unrelated roles. Prepare depends on selector; surface flag depends on exit. */
internal object DexRoleCache {
    enum class Outcome(val terminal:Boolean) {
        MATCHED(true), NO_MATCH(true), AMBIGUOUS(true), DEFERRED(false), ERROR(false)
    }
    fun outcome(failed:Boolean,valid:Boolean,candidates:Int,matched:Boolean):Outcome=when {
        failed->Outcome.ERROR
        !valid->Outcome.DEFERRED
        candidates==0->Outcome.NO_MATCH
        candidates>1->Outcome.AMBIGUOUS
        matched->Outcome.MATCHED
        else->Outcome.DEFERRED
    }
    enum class Owner { NONE,MENU,HOST }
    data class Descriptor(val storageKey:String,val dependencies:Set<String>,val owner:Owner,val pools:Map<String,Int>)
    private val descriptors=linkedMapOf(
        "gesture" to Descriptor("owners",emptySet(),Owner.NONE,mapOf("owners" to 24)),
        "popup" to Descriptor("popup",emptySet(),Owner.NONE,mapOf("popups" to 8)),
        "selector" to Descriptor("quality",emptySet(),Owner.NONE,mapOf("qualities" to 8)),
        "controller" to Descriptor("quality_controller",setOf("selector"),Owner.NONE,mapOf("controllers" to 8)),
        "prepared" to Descriptor("quality_prepared",emptySet(),Owner.NONE,mapOf("preparedOwners" to 24)),
        "menu-layout" to Descriptor("menu_fields",emptySet(),Owner.MENU,mapOf("menuLayouts" to 8)),
        "menu-entry" to Descriptor("menu_entry",emptySet(),Owner.MENU,mapOf("menuEntries" to 8,"menuImages" to 16)),
        "live-feed" to Descriptor("live_routes",emptySet(),Owner.NONE,mapOf("liveRoutes" to 24)),
        "live-raw" to Descriptor("live_raw",emptySet(),Owner.NONE,mapOf("rawConverters" to 8)),
        HomeDrawerGame.ROUTE to Descriptor("home_drawer_sections",emptySet(),Owner.NONE,mapOf("homeDrawerSections" to 8)),
        "sidebar" to Descriptor("sidebar_model",emptySet(),Owner.NONE,mapOf("sidebarModels" to 8)),
        "model-binding" to Descriptor("model_binding",emptySet(),Owner.HOST,mapOf("modelBindings" to 8)),
        "swipe-release" to Descriptor("swipe_release",emptySet(),Owner.NONE,mapOf("swipeResets" to 8,"swipeSwitches" to 8)),
        "swipe-geometry" to Descriptor("swipe_geometry",emptySet(),Owner.NONE,mapOf("swipeGeometry" to 8)),
        "series-page" to Descriptor("series_page",emptySet(),Owner.NONE,mapOf("pageActivities" to 8,"pagePresenters" to 8)),
        "native-entry" to Descriptor("native_entry",emptySet(),Owner.NONE,mapOf("entryRoles" to 8,"entryAdapters" to 8)),
        "series-exit" to Descriptor("series_exit",emptySet(),Owner.NONE,mapOf("exitTransfers" to 8,"exitManagers" to 8,"exitExtras" to 8)),
        "render-attach" to Descriptor("render_attach",emptySet(),Owner.HOST,mapOf("renderAttaches" to 8)),
        NativeRendererGeometry.ROUTE to Descriptor("renderer_geometry",emptySet(),Owner.NONE,mapOf("renderGeometry" to 8)),
        "renderer-modes" to Descriptor("renderer_modes",emptySet(),Owner.HOST,mapOf("renderModes" to 8)),
        "surface-flag" to Descriptor("surface_flag",setOf("series-exit"),Owner.HOST,mapOf("surfaceFlags" to 8)),
        "radio-mode" to Descriptor("radio_mode",emptySet(),Owner.HOST,mapOf("radioModes" to 8)),
        "mine-shortcuts" to Descriptor("mine_shortcuts",emptySet(),Owner.NONE,mapOf("mineShortcuts" to 8)),
        "main-drawer" to Descriptor("main_drawer",emptySet(),Owner.NONE,mapOf("mainDrawers" to 8)),
        "feed-continuity" to Descriptor("feed_continuity",emptySet(),Owner.NONE,mapOf("feedContinuityRoutes" to 8)),
        "same-product-hotspots" to Descriptor("same_product_hotspots",emptySet(),Owner.NONE,mapOf("hotspotRoutes" to 8)),
        "extra-surface-output" to Descriptor("extra_surface_output",emptySet(),Owner.NONE,mapOf("extraOutputs" to 8,"extraSdk" to 4)),
        "feed-ad" to Descriptor("feed_ad",emptySet(),Owner.NONE,mapOf("feedAds" to 8)),
        NativeLandscapeCapability.ROUTE to Descriptor("portrait_landscape_capability",emptySet(),Owner.NONE,mapOf("landscapeCapabilities" to 8)),
        NativeBottomTabFactory.ROUTE to Descriptor("native_bottom_tab_factory",emptySet(),Owner.NONE,mapOf("bottomTabFactories" to 8)),
        NativeMineBadgePorts.Kind.DOT.route to Descriptor("native_mine_badge_dot",emptySet(),Owner.NONE,mapOf("mineBadgeDot" to 8)),
        NativeMineBadgePorts.Kind.TEXT.route to Descriptor("native_mine_badge_text",emptySet(),Owner.NONE,mapOf("mineBadgeText" to 8)),
        NativeMineBadgePorts.Kind.GATE.route to Descriptor("native_mine_badge_gate",emptySet(),Owner.NONE,mapOf("mineBadgeGate" to 8)),
        NativeMineBadgePorts.Kind.SIDEBAR.route to Descriptor("native_mine_badge_sidebar",emptySet(),Owner.NONE,mapOf("mineBadgeSidebar" to 8)),
        NativeMineBadgeAction.ROUTE to Descriptor("native_mine_badge_action",emptySet(),Owner.NONE,mapOf("mineBadgeActions" to 8)),
        NativeLandscapeCommentAction.ROUTE to Descriptor("native_landscape_comment",emptySet(),Owner.NONE,mapOf("landscapeCommentActions" to 8)),
        NativeCommentAction.ROUTE to Descriptor("native_comment_event",emptySet(),Owner.NONE,mapOf("commentActions" to 8)),
        NativeComposeCatalog.ROUTE to Descriptor("native_compose_catalog",emptySet(),Owner.NONE,mapOf("composeCatalogs" to 8)),
        NativeCatalogEpisode.ROUTE to Descriptor("native_catalog_episode",setOf(NativeComposeCatalog.ROUTE),Owner.NONE,mapOf("catalogEpisodes" to 8)),
        NativeTextCatalogEpisode.FRAME to Descriptor("native_catalog_frame",emptySet(),Owner.NONE,mapOf("textCatalogFrames" to 8)),
        NativeTextCatalogEpisode.HANDLER to Descriptor("native_catalog_handler",emptySet(),Owner.NONE,mapOf("textCatalogHandlers" to 8)),
        NativePauseIcon.ROUTE to Descriptor("native_pause_icon",emptySet(),Owner.NONE,mapOf("pauseIcons" to 8)),
        BottomCommercePromoContract.ROUTE to Descriptor("bottom_commerce_promo",emptySet(),Owner.NONE,mapOf("bottomCommercePromos" to 8)),
        BottomCommercePromoContract.COUPON_ROUTE to Descriptor("bottom_commerce_coupon",emptySet(),Owner.NONE,mapOf("bottomCommerceCoupons" to 8)),
        BottomCommercePromoContract.NATIVE_RENDER_ROUTE to Descriptor("bottom_commerce_native_render",emptySet(),Owner.NONE,mapOf("bottomCommerceNativeRender" to 8)),
        BottomCommercePromoContract.KMP_RENDER_ROUTE to Descriptor("bottom_commerce_kmp_render",emptySet(),Owner.NONE,mapOf("bottomCommerceKmpRender" to 8)),
        DynamicPromoPolicy.COUPON_ROUTE to Descriptor("pendant_coupon_tip",emptySet(),Owner.NONE,mapOf("pendantCoupons" to 8)),
        DynamicPromoPolicy.MINE_ROUTE to Descriptor("mine_activity_carousel",emptySet(),Owner.NONE,mapOf("mineCarousels" to 8)),
        "pause-ad-request" to Descriptor("pause_ad_request",emptySet(),Owner.NONE,mapOf("pauseAds" to 8)),
        NativeSettingsRows.ROUTE to Descriptor("native_official_settings_rows",emptySet(),Owner.NONE,mapOf("settingsRows" to 8)),
        NativeFeedRefresh.ROUTE to Descriptor("native_feed_manual_refresh",emptySet(),Owner.NONE,mapOf("feedRefreshGates" to 8)),
        VideoShopEngineRead.ROUTE to Descriptor("videoshop_engine_read",emptySet(),Owner.NONE,mapOf("videoShopReads" to 8)),
        NativeHomePagerFilter.RESPONSE_ROUTE to Descriptor("native_home_pager_response",emptySet(),Owner.NONE,mapOf("homePagerResponses" to 8)),
        NativeDownloadQuality.SELECTION_ROUTE to Descriptor("native_download_selection",emptySet(),Owner.NONE,mapOf("downloadSelections" to 8)),
        NativeDownloadConfig.ROUTE to Descriptor("download_config",emptySet(),Owner.NONE,mapOf("downloads" to 8)),
        NativeTabSwitchContract.ROUTE to Descriptor("native_tab_switch",emptySet(),Owner.NONE,mapOf("nativeTabSwitches" to 8)),
        NativeTimelineContract.ROUTE to Descriptor("native_timeline_track",emptySet(),Owner.NONE,mapOf("nativeTimelines" to 8)),
        NativeOledActions.ROUTE to Descriptor("native_oled_actions",emptySet(),Owner.NONE,mapOf("nativeOled" to 8)),
        NativeEpisodeQueue.ROUTE to Descriptor("native_episode_queue",emptySet(),Owner.NONE,mapOf("episodeQueues" to 8)),
    )
    val roles:Set<String> get()=descriptors.keys
    fun descriptor(role:String):Descriptor=descriptors.getValue(role)
    fun storageKey(role:String):String=descriptor(role).storageKey
    fun candidateLimit(role:String,name:String):Int =
        if(role=="series-page-listener" && name=="pageListeners")8 else descriptor(role).pools.getValue(name)
    /** Corrupt or incomplete per-role records are rescanned without discarding unrelated roles. */
    fun invalidOutcomes(completed:Set<String>,read:(String)->String?):Set<String> =
        (completed intersect roles).filterTo(linkedSetOf()) { role->
            val outcome=read(role)?.let { runCatching { Outcome.valueOf(it) }.getOrNull() }
            outcome?.terminal!=true
        }
    fun reusable(completed:Set<String>,invalid:Set<String>):Set<String> {
        var result=(completed intersect roles)-invalid
        while(true) {
            val next=result.filterTo(linkedSetOf()) { role->descriptor(role).dependencies.all { it in result } }
            if(next==result)return next
            result=next
        }
    }
    fun requested(reusable:Set<String>,hasMenuOwner:Boolean,hasHostOwner:Boolean=true):Set<String> =
        (roles-reusable).filterTo(linkedSetOf()) { role->
            when(descriptor(role).owner) { Owner.NONE->true;Owner.MENU->hasMenuOwner;Owner.HOST->hasHostOwner }
        }
}

