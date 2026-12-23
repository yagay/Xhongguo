package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test
import com.yagay.xhongguo.ui.SettingsSchema
import com.yagay.xhongguo.ui.SettingsGroups
import com.yagay.xhongguo.ui.AccordionState

class SettingsSchemaTest {
    @Test fun hostHotfixIsAnOptInRestartSettingWithBackupAndDiagnostics() {
        val key=SettingsKeys.BLOCK_HOST_HOTFIX
        val row=SettingsSchema.visibleItems.single { it.key==key }
        assertEquals(false,SettingsSchema.defaults(row)[key])
        assertTrue(SettingsCatalog.definition(key).restartRequired)
        assertEquals(SettingsCatalog.Page.MODULE,SettingsCatalog.page(key))
        assertEquals(true,SettingsTransaction.backupValue(key,true))
        val remote=RemoteConfigPolicy.decode(mapOf(RemoteConfigPolicy.SCHEMA to 1,
            RemoteConfigPolicy.REVISION to 1L,"master_on" to true,key to true))
        assertEquals(true,remote?.values?.get(key))
        for(route in listOf("host-reparo-init","host-reparo-local","host-reparo-remote"))
            assertEquals(setOf(key),FeatureTraceCatalog.routeFeatures(route))
    }
    @Test fun allOriginalVisibleSettingsHaveAUniqueDefinition() {
        val items = SettingsSchema.items
        assertEquals(items.size, items.map { it.key }.distinct().size)
        val defaults = items.flatMap { SettingsSchema.defaults(it).keys }.toSet()
        assertTrue(defaults.containsAll(listOf("master_on", "system_media_playback", "in_app_mini_player",
            "in_app_continuous_playback", "audio_external_pause", "audio_external_auto_resume",
            "audio_external_resume_delay_ms", "default_speed_value", "ui_theme", "ui_density", "ui_color",
            "download_limit_one_day_episode", "download_limit_one_day_series", "download_limit_total_series")))
    }
    @Test fun playerControlsHaveUniqueKeysAndIndependentDefaults() {
        val options = PlayerControlPolicy.options
        assertEquals(options.size, PlayerControlPolicy.keys.size)
        assertEquals(PlayerControlPolicy.Item.entries.count { it.home }, options.count { it.scope == PlayerControlPolicy.Scope.HOME })
        val topSeries = setOf(PlayerControlPolicy.Item.SERIES_BACK, PlayerControlPolicy.Item.SERIES_EPISODE, PlayerControlPolicy.Item.SERIES_MORE)
        assertEquals(topSeries, options.filter { it.item in topSeries && it.scope == PlayerControlPolicy.Scope.SERIES }.map { it.item }.toSet())
        assertTrue(options.none { it.item in topSeries && it.scope == PlayerControlPolicy.Scope.HOME })
        val speed = options.filter { it.item == PlayerControlPolicy.Item.SPEED_ENTRY }
        assertEquals(PlayerControlPolicy.Scope.entries.toSet(), speed.map { it.scope }.toSet())
        assertTrue(speed.all { !SettingsCatalog.definition(it.key).defaultEnabled })
        val keys = SettingsSchema.items.filter { it.page == SettingsCatalog.Page.CONTROLS }.map { it.key }
        val navigation=PlayerControlPolicy.keys.filter(SettingsCatalog::isNavigationKey).toSet()
        assertTrue(keys.containsAll(PlayerControlPolicy.keys-navigation-SettingsCatalog.progressKeys))
        assertTrue(SettingsCatalog.progressKeys.all { SettingsCatalog.page(it)==SettingsCatalog.Page.DISPLAY })
        assertTrue(keys.none { it in navigation })
        assertTrue(navigation.all { SettingsCatalog.page(it)==SettingsCatalog.Page.CONTENT })
        assertTrue(keys.contains("restore_controls_pause"))
        assertTrue(listOf("control_hide","player_bar").all { SettingsCatalog.page(it)==SettingsCatalog.Page.CONTROLS })
        assertEquals(SettingsCatalog.Page.DISPLAY,SettingsCatalog.page("progress_off"))
        assertEquals(keys.size, keys.distinct().size)
        for (key in PlayerControlPolicy.keys) {
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
            val expectedParents = when {
                key == "player_control_home_red_dot" -> emptyList()
                key in navigation -> listOf(PlayerControlPolicy.NAVIGATION_MASTER)
                else -> listOf(PlayerControlPolicy.MASTER)
            }
            assertEquals(key, expectedParents, SettingsCatalog.definition(key).parentKeys)
        }
        val only = options.first()
        assertEquals(setOf(only), PlayerControlPolicy.selected { it == PlayerControlPolicy.MASTER || it == only.key })
        assertTrue(PlayerControlPolicy.selected { it == only.key }.isEmpty())
    }
    @Test fun mineBadgeHasIndependentOptInAndMasterGate() {
        val key = "player_control_home_red_dot"
        val definition = SettingsCatalog.definition(key)
        assertFalse(definition.defaultEnabled)
        assertTrue(definition.parentKeys.isEmpty())
        assertEquals(SettingsCatalog.Page.CONTENT, SettingsCatalog.page(key))
        val runtime = com.yagay.xhongguo.hooks.RuntimeFeatureSettings.read(mapOf(
            "master_on" to true, PlayerControlPolicy.MASTER to false,
            PlayerControlPolicy.NAVIGATION_MASTER to false, key to true))
        assertTrue(runtime.master && runtime.hideMineBadge)
        val disabled = com.yagay.xhongguo.hooks.RuntimeFeatureSettings.read(mapOf(
            "master_on" to false, PlayerControlPolicy.NAVIGATION_MASTER to false, key to true))
        assertFalse(disabled.master && disabled.hideMineBadge)
        val default = com.yagay.xhongguo.hooks.RuntimeFeatureSettings.read(mapOf("master_on" to true))
        assertFalse(default.hideMineBadge)
    }
    @Test fun mainLegacyAccountOptionsAreVisibleAndOptIn() {
        for (key in listOf("vip_unlock", "vip_icon")) {
            assertEquals(1, SettingsSchema.items.count { it.key == key })
            assertEquals(SettingsCatalog.Page.MODULE, SettingsCatalog.page(key))
            assertFalse(SettingsCatalog.definition(key).defaultEnabled)
        }
    }
    @Test fun legacyVisibilitySwitchesNoLongerAppear() {
        val keys = SettingsSchema.items.map { it.key }.toSet()
        assertTrue(keys.containsAll(setOf("oled_protect", "app_playback_mode")+VideoGesturePolicy.keys))
        assertTrue(keys.intersect(setOf("auto_hide_unsupported", "show_unsupported", "show_experimental")).isEmpty())
        for (state in FeatureAvailabilityPolicy.State.entries)
            for (autoHide in listOf(false, true))
                for (showUnsupported in listOf(false, true))
                    assertTrue(FeatureAvailabilityPolicy.visible(state, autoHide, showUnsupported))
    }
    @Test fun advertisingSettingsHaveOneDedicatedPage() {
        val ads = SettingsSchema.items.filter { it.page == SettingsCatalog.Page.ADS }
        assertEquals(AdCleanupPolicy.keys + AdCleanupPolicy.minePromotionKeys + AdCleanupPolicy.MASTER,
            ads.map { it.key }.toSet())
        assertEquals(ads.size, ads.map { it.key }.distinct().size)
        assertTrue(ads.all { it.group == "广告清理" })
        assertTrue(ads.filter { it.key != AdCleanupPolicy.MASTER }.all { it.parents == listOf(AdCleanupPolicy.MASTER) })
        assertTrue(SettingsSchema.items.none { it.key == "ad_block" })
        assertFalse(SettingsCatalog.definition("mine_hide_gold").defaultEnabled)
        assertFalse(SettingsCatalog.definition("mine_hide_banner").defaultEnabled)
    }
    @Test fun modeResetIsAtomicAndDoesNotChangeSystemMedia() {
        val item = SettingsSchema.items.single { it.key == "app_playback_mode" }
        val defaults = SettingsSchema.defaults(item)
        assertEquals(mapOf("in_app_continuous_playback" to false, "in_app_mini_player" to false,
            "in_app_audio_bar" to false), defaults)
        assertFalse(defaults.containsKey("system_media_playback"))
        assertTrue(defaults.keys.all { it in ModuleSettingsStore.BOOLEANS })
        assertFalse(ModuleSettingsStore.defaultBoolean("in_app_audio_bar"))
        assertEquals(SettingsCatalog.Page.BACKGROUND, item.page)
    }
    @Test fun accordionCoversAllSettingsAndDoesNotDuplicateRows() {
        val items = SettingsSchema.items
        assertTrue(items.all { it.page==SettingsCatalog.Page.HOME || it.page in SettingsCatalog.allPages })
        for (page in SettingsCatalog.allPages) {
            val expected=items.filter { it.page==page }.map { it.key }.toSet()
            val direct=items.filter { it.page==page && SettingsGroups.direct(it) }.map { it.key }
            val groups=if (page==SettingsCatalog.Page.CONTROLS)
                SettingsGroups.scopes.flatMap { SettingsGroups.groups(page,it,items) }.distinctBy { it.id }
            else SettingsGroups.groups(page,PlayerControlPolicy.Scope.HOME,items)
            val actual=direct+groups.flatMap { it.items }.map { it.key }
            assertEquals(expected,actual.toSet())
            assertTrue(actual.groupingBy { it }.eachCount().all { (key,count)->
                count==1 || page==SettingsCatalog.Page.CONTROLS && key in SettingsGroups.sharedScopeModes && count==SettingsGroups.scopes.size
            })
        }
        val ads=SettingsGroups.groups(SettingsCatalog.Page.ADS,PlayerControlPolicy.Scope.HOME,items)
        assertEquals(4,ads.size)
        assertEquals(setOf("ad_hide_mini_game","ad_hide_pugc","ad_hide_types","ad_hide_tags"),
            ads.single { it.title=="刷剧内容过滤" }.items.map { it.key }.toSet())
    }
    @Test fun accordionOpensOnlyOneSiblingAndBackCollapses() {
        val state=AccordionState()
        state.togglePage(SettingsCatalog.Page.CONTROLS)
        state.toggleGroup("top")
        state.toggleGroup("right")
        assertEquals("right",state.group)
        state.selectScope(PlayerControlPolicy.Scope.SERIES)
        assertNull(state.group)
        state.toggleGroup("right")
        state.togglePage(SettingsCatalog.Page.ADS)
        assertNull(state.group)
        assertEquals(SettingsCatalog.Page.ADS,state.page)
        assertTrue(state.back())
        assertEquals(SettingsCatalog.Page.HOME,state.page)
        assertFalse(state.back())
    }
    @Test fun childPagesReturnToTheirParentAndSmallPagesAreDirect() {
        val state=AccordionState()
        state.open(SettingsCatalog.Page.CONTROLS)
        assertTrue(state.back())
        assertEquals(SettingsCatalog.Page.CONTENT,state.page)
        val playback=SettingsGroups.groups(SettingsCatalog.Page.PLAYER,PlayerControlPolicy.Scope.HOME,SettingsSchema.visibleItems)
        assertEquals(setOf("基本播放","音频中断与恢复","手势操作"),playback.map { it.title }.toSet())
        assertTrue(playback.all { SettingsGroups.collapsible(SettingsCatalog.Page.PLAYER,it) })
        val background=SettingsGroups.groups(SettingsCatalog.Page.BACKGROUND,PlayerControlPolicy.Scope.HOME,SettingsSchema.visibleItems)
        assertEquals(setOf("系统后台播放","应用内持续播放","小窗与播放条"),background.map { it.title }.toSet())
    }
    @Test fun copyScopeOnlyChangesSharedDestinationKeys() {
        val values=SettingsGroups.copyScope(PlayerControlPolicy.Scope.HOME) { true }
        assertTrue(values.isNotEmpty())
        assertTrue(values.keys.all { it.startsWith("player_control_series_") })
        assertTrue(values.filterKeys { it !in SettingsConsolidation.aliases }.values.all { it })
        assertTrue(values.filterKeys { it in SettingsConsolidation.aliases }.values.none { it })
        assertTrue(PlayerControlPolicy.MASTER !in values)
    }
    @Test fun doubleTapShowsExactlyTwoOrientationSelectors() {
        val rows=SettingsSchema.visibleItems.filter { it.kind==SettingsSchema.Kind.DOUBLE_TAP_MODE }
        assertEquals(VideoGesturePolicy.keys,rows.map { it.key }.toSet())
        assertEquals(2,rows.size)
        assertTrue(SettingsSchema.items.none { it.key in VideoGesturePolicy.legacyKeys })
        for(item in rows) {
            assertEquals(SettingsCatalog.Page.PLAYER,item.page)
            assertEquals(mapOf(item.key to VideoGesturePolicy.OFFICIAL),SettingsSchema.defaults(item))
            assertTrue(SettingsSchema.search("双击 点赞").any { it.key==item.key })
        }
        assertTrue(SettingsSchema.visibleItems.any { it.key==VideoGesturePolicy.MENU })
    }
    @Test fun menuAndDisplaySettingsHaveDedicatedCategories() {
        assertTrue((VideoMenuPolicy.keys+VideoMenuPolicy.MASTER+DanmakuMenuPolicy.keys).all { SettingsCatalog.page(it)==SettingsCatalog.Page.MENUS })
        assertTrue((TimelinePreferences.keys+setOf("timeline_enabled","timeline_home","timeline_series","series_current_episode_label")).all { SettingsCatalog.page(it)==SettingsCatalog.Page.DISPLAY })
        val menu=SettingsGroups.groups(SettingsCatalog.Page.MENUS,PlayerControlPolicy.Scope.HOME,SettingsSchema.visibleItems)
        assertEquals(2,menu.size)
        assertEquals(menu.size,menu.map { it.id }.toSet().size)
        assertTrue(menu.all { it.icon.isNotBlank() })
        assertTrue(SettingsSchema.search("原生延迟释放播放器").any { it.key=="native_swipe_delayed_release" })
    }
    @Test fun sixRootsAndPositionGroupsCoverVisibleSettings() {
        assertEquals(listOf(SettingsCatalog.Page.PLAYER,SettingsCatalog.Page.BACKGROUND,SettingsCatalog.Page.DISPLAY,
            SettingsCatalog.Page.CONTENT,SettingsCatalog.Page.ADS,SettingsCatalog.Page.MODULE),SettingsCatalog.categories)
        assertTrue(SettingsSchema.visibleItems.none { it.page==SettingsCatalog.Page.UNCLASSIFIED || SettingsGroups.groupName(it)=="未分类" })
        for(scope in SettingsGroups.scopes) {
            val groups=SettingsGroups.groups(SettingsCatalog.Page.CONTROLS,scope,SettingsSchema.visibleItems)
            assertEquals(listOf("顶部工具","右侧区域","作品信息区域","底部区域"),
                groups.filter { it.title in setOf("顶部工具","右侧区域","作品信息区域","底部区域") }.map { it.title })
        }
        val display=SettingsGroups.groups(SettingsCatalog.Page.DISPLAY,PlayerControlPolicy.Scope.HOME,SettingsSchema.visibleItems)
        val progress=display.single { it.title=="进度条隐藏" }
        val timeline=display.single { it.title=="播放时间" }
        val style=display.single { it.title=="时间样式" }
        assertTrue(progress.items.map { it.key }.containsAll(SettingsCatalog.progressKeys+"progress_off"))
        assertEquals(setOf("timeline_enabled","timeline_home","timeline_series"),timeline.items.map { it.key }.toSet())
        assertEquals(TimelinePreferences.keys,style.items.map { it.key }.toSet())
        assertEquals(5,display.size)
        assertTrue(display.single { it.title=="集数显示" }.items.any { it.key=="series_current_episode_label" })
        assertTrue(SettingsSchema.visibleItems.filter { it.key in SettingsCatalog.progressKeys }.all { it.title.contains("进度条") && SettingsGroups.scope(it)==null })
        assertTrue(SettingsGroups.copyScope(PlayerControlPolicy.Scope.HOME) { true }.keys.intersect(SettingsCatalog.progressKeys).isEmpty())
        val menu=SettingsGroups.groups(SettingsCatalog.Page.MENUS,PlayerControlPolicy.Scope.HOME,SettingsSchema.visibleItems)
        assertEquals(VideoMenuPolicy.ALLOWLIST,menu.first().items.first().key)
        assertEquals(DanmakuMenuPolicy.DISABLE,menu.last().items.first().key)
    }
    @Test fun playbackModeAndFavoritesFollowActualSettingTypes() {
        for(mode in 0..3) {
            assertEquals(mode==3,SettingsGroups.modeRelevant("mini_window_ratio",mode,false))
            assertEquals(mode!=0,SettingsGroups.modeRelevant("continuity_protect_unknown_pause",mode,false))
            assertEquals(mode==2,SettingsGroups.modeRelevant("mini_audio_bar_theme",mode,false))
        }
        assertTrue(SettingsGroups.modeRelevant("mini_audio_bar_theme",3,true))
        assertTrue(SettingsGroups.favorite(SettingsSchema.visibleItems.single { it.key=="app_playback_mode" }))
        assertTrue(SettingsGroups.favorite(SettingsSchema.visibleItems.single { it.key==SettingsKeys.MAX_QUALITY }))
    }
    @Test fun searchUsesMultipleTermsAndAliases() {
        assertTrue(SettingsSchema.search("小窗 保活").any { it.key == "app_playback_mode" })
        assertTrue(SettingsSchema.search("音频 恢复").any { it.key == "audio_external_auto_resume" })
        assertTrue(SettingsSchema.search("不存在的功能123").isEmpty())
    }
    @Test fun highestDownloadQualityIsAnIndependentDefaultOnSwitch() {
        val key=SettingsKeys.DOWNLOAD_MAX_QUALITY
        assertTrue(SettingsRegistry.booleanKeys.contains(key))
        assertTrue(SettingsRegistry.defaultBoolean(key))
        assertEquals(SettingsCatalog.Page.PLAYER,SettingsCatalog.page(key))
        assertTrue(SettingsCatalog.definition(key).parentKeys.isEmpty())
        assertFalse(SettingsCatalog.definition(key).restartRequired)
        assertTrue(SettingsSchema.visibleItems.none { it.key==key })
        val item=SettingsSchema.visibleItems.single { it.key==SettingsKeys.MAX_QUALITY }
        assertEquals(SettingsSchema.Kind.QUALITY_MODE,item.kind)
        assertEquals(SettingsCatalog.Page.PLAYER,item.page)
        assertEquals(QualityModePolicy.values(0)+mapOf(key to true),SettingsSchema.defaults(item))
        assertEquals(SettingsKeys.MAX_QUALITY,SettingsSchema.presentationKey(key))
        assertTrue(SettingsSchema.search("最高下载画质").any { it.key==SettingsKeys.MAX_QUALITY })
        assertFalse(key in QualityModePolicy.values(1))
        val defaults=com.yagay.xhongguo.hooks.RuntimeFeatureSettings.read(mapOf("master_on" to true))
        assertTrue(defaults.downloadMaxQuality)
        val disabled=com.yagay.xhongguo.hooks.RuntimeFeatureSettings.read(mapOf("master_on" to true,key to false,SettingsKeys.MAX_QUALITY to true))
        assertFalse(disabled.downloadMaxQuality)
        assertTrue(disabled.maxQuality)
    }
}
