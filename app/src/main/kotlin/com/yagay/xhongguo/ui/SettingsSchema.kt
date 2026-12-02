package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SettingsKeys

import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.VideoMenuPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.TimelinePreferences

/** UI-only schema. Existing configuration keys remain authoritative. */
internal object SettingsSchema {
    enum class Kind { CUSTOM_COLOR, SWITCH, MODE, SPEED, DELAY, LIMITS, THEME, DENSITY, COLOR, ACTION_VISIBILITY, SPEED_MODE, DOWNLOAD_MODE, MINI_RATIO, MINI_AUDIO_THEME, QUALITY_MODE, TIMELINE_PARAMETER }
    data class Item(val key: String, val title: String, val summary: String, val group: String,
        val kind: Kind = Kind.SWITCH, val aliases: String = "", val note: String = "") {
        private val definition get()=com.yagay.xhongguo.SettingsRegistry.descriptor(key,true)?.catalog ?: SettingsCatalog.definition(key)
        val page get()=definition.page
        val parents get()=definition.parentKeys
    }
    private val baseItems = listOf(
        Item("master_on", "模块总开关", "控制模块功能", "常用"),
        Item("system_media_playback", "系统媒体后台播放", "通过系统媒体卡片控制原播放器", "后台播放", note = "实验功能 · 原生生命周期可能限制播放"),
        Item("app_playback_mode", "应用内播放模式", "同一播放会话：纯音频、迷你播放条或视频小窗", "应用内播放", Kind.MODE, "小窗 后台 保活"),
        Item("continuity_protect_unknown_pause", "默认持续播放", "未明确获准的普通暂停请求默认保护当前会话；关闭后使用原有页面识别策略", "应用内播放", aliases="停止许可 暂停保护 通用兼容"),
        Item("continuity_protect_unknown_stop", "保护普通停止请求", "实验功能：保护当前会话的非明确 stop 请求；资源释放、错误与切集始终放行", "应用内播放", aliases="stop 停止保护"),
        Item("mini_fallback_bar","小窗失败时显示迷你播放条","视频宿主不可用时保持原会话，关闭则仅保留音频","应用内播放"),
        Item("mini_audio_bar_theme", "迷你播放条主题", "自动跟随红果主题、始终浅色或始终深色；仅影响迷你播放条", "应用内播放", Kind.MINI_AUDIO_THEME, "夜间模式 黑暗模式 颜色"),
        Item("mini_window_ratio", "小窗显示比例", "自动适配、固定 9:16 或裁剪填充（固定宿主支持裁剪）", "应用内播放", Kind.MINI_RATIO, "黑边 比例 裁剪 填充"),
        Item("audio_external_pause", "其他应用播放时暂停", "检测实际媒体音频", "其他应用音频", note = "需要系统框架作用域；首次启用后重启手机"),
        Item("audio_external_auto_resume", "停止后自动恢复", "仅恢复被中断的原视频", "其他应用音频"),
        Item("audio_external_resume_delay_ms", "恢复延迟", "其他应用停止后等待", "其他应用音频", Kind.DELAY),
        Item("audio_call_pause", "通话时暂停", "检测铃声与通话", "通话"),
        Item("audio_call_auto_resume", "通话结束自动恢复", "同一视频才恢复", "通话"),
        Item("audio_focus_pause", "丢失焦点时暂停", "其他应用抢占音频焦点", "音频焦点"),
        Item("audio_focus_auto_resume", "恢复焦点后播放", "仅临时焦点中断", "音频焦点"),
        Item("audio_focus_pause_duck", "降低音量请求时暂停", "普通提示音默认不暂停", "音频焦点"),
        Item(SettingsKeys.MAX_QUALITY, "播放画质策略", "官方默认、全链路最高画质、流畅优先或复用原生预准备画质", "播放", Kind.QUALITY_MODE, "清晰度 预加载 缓存"),
        Item("native_swipe_delayed_release", "原生延迟释放播放器", "仅在前台滑动中启用官方待释放机制，降低切集主线程压力；可能短时增加资源占用", "播放", aliases = "滑动 卡顿 预解码 延迟释放"),
        Item("default_speed", "默认播放倍速", "为短剧设置默认倍速", "播放"),
        Item("default_speed_value", "播放倍速", "选择具体倍速", "播放", Kind.SPEED),
        Item("series_current_episode_label", "选集入口显示当前集数", "将底部“选集/合集”改为“第12集”等当前集数，保留总集数和点击功能", "播放器界面", aliases = "全集播放 底部选集 当前集数"),
        Item("timeline_enabled", "播放时间显示", "当前时间 / 总时长；保留原生进度条，自动横向避让", "播放时间"),
        *TimelinePreferences.specs.map { Item(it.key,it.title,it.summary,"播放时间",Kind.TIMELINE_PARAMETER) }.toTypedArray(),
        Item("timeline_home", "首页刷剧显示时间", "在首页视频进度条显示时间", "播放时间"),
        Item("timeline_series", "全集及合集显示时间", "在全集或独立合集播放页显示时间", "播放时间"),
        Item(SettingsKeys.DISABLE_DOUBLE_TAP, "禁用视频双击", "开启后双击不执行点赞或其他动作；关闭恢复官方行为", "手势", aliases = "双击 点赞 评论 禁用手势"),
        Item("pull_refresh", "禁用首页下拉刷新", "关闭刷新手势与提示", "手势", aliases="禁用下拉刷新"),
        Item("top_zone", "拦截顶部下滑", "拦截顶部区域下滑手势", "手势"),
        Item("status_bar", "隐藏状态栏", "沉浸显示", "沉浸显示"),
        Item(SettingsKeys.HIDE_SYSTEM_NAVIGATION, "隐藏底部小白条", "仅手势导航有效", "沉浸显示"),
        Item(SettingsKeys.LEGACY_CLEAR_SCREEN, "原有整组清屏", "保留原有清屏行为；启用时独立清理暂让位", "原有清屏模式"),
        Item(SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR, "隐藏选集相关控件", "原有联播页面整组隐藏", "原有清屏模式"),
        Item(SettingsKeys.LEGACY_HIDE_PROGRESS, "全局隐藏视频进度条", "原有进度条清理；独立模式可按页面选择", "原有清屏模式"),
        Item("restore_controls_pause", "暂停时恢复隐藏控件", "暂停时恢复，继续播放时按规则隐藏", "原有清屏模式"),
        Item(PlayerControlPolicy.MASTER, "独立控件清理", "按播放页面单独选择；不改变底部导航，旧版清屏规则单独管理", "独立清理"),
        Item(PlayerControlPolicy.NAVIGATION_MASTER,"自定义底部导航隐藏","独立控制首页、剧场、我的入口与消息红点；商城开关单独生效","底部导航"),
        Item("disable_shopping_mall", "禁用商城", "隐藏商城入口，保留剧场", "底部导航"),
        Item("hide_mine_shortcuts", "隐藏我的快捷入口", "逐项选择隐藏内容；修改后重启红果", "我的 · 快捷入口"),
        Item("mine_hide_benefits", "隐藏福利", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_orders", "隐藏订单", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_messages", "隐藏消息", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_games", "隐藏游戏", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_following", "隐藏追更", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("hide_mine_drawer", "清理右侧菜单", "原生列表过滤；修改后重启红果", "我的 · 右侧菜单"),
        Item("mine_hide_creator", "隐藏创作者中心", "隐藏对应右侧菜单项", "我的 · 右侧菜单"),
        Item("mine_hide_wallet", "隐藏我的钱包", "隐藏对应右侧菜单项", "我的 · 右侧菜单"),
        Item("mine_hide_membership", "隐藏会员中心", "隐藏对应右侧菜单项", "我的 · 右侧菜单"),
        Item("mine_hide_game_center", "隐藏游戏中心", "隐藏对应右侧菜单项", "我的 · 右侧菜单"),
        *com.yagay.xhongguo.DanmakuMenuPolicy.options.map { (key,title) -> Item(key,title,"仅控制点击弹幕后出现的操作菜单，不隐藏弹幕","播放器 · 弹幕菜单",note="7.4.2.32 原生合同，效果待验证") }.toTypedArray(),
        Item(VideoMenuPolicy.MASTER, "清理播放器长按菜单", "独立隐藏原生菜单项；不改变播放设置", "播放器 · 长按菜单"),
        Item("vip_unlock", "解锁 VIP", "main 原有功能，默认关闭；最新版客户端效果待验证", "账号与会员", note = "历史兼容功能"),
        Item("vip_icon", "显示 VIP 图标", "保留 main 原有配置；原版未实现独立图标 Hook", "账号与会员", note = "仅保存设置，暂无独立显示效果"),
        Item(AdCleanupPolicy.MASTER, "广告清理总开关", "统一管理已适配广告；关闭后保留各分类选择，建议重启红果", "广告清理"),
        Item("ui_theme", "主题", "浅色、深色、纯黑或跟随系统", "外观", Kind.THEME),
        Item("ui_density", "界面密度", "标准或紧凑", "外观", Kind.DENSITY),
        Item("ui_color", "主题颜色", "预设配色、系统取色或自定义颜色", "外观", Kind.COLOR),
        Item("ui_custom_rgb", "自定义主题颜色", "输入 HEX 色值，保存后自动应用自定义主题", "外观", Kind.CUSTOM_COLOR),
        Item("notification_menu", "通知栏快捷菜单", "需要红果通知权限", "模块入口",aliases="快捷入口"),
        Item("video_longpress_settings", "视频长按菜单入口", "在原生菜单列表末尾添加X红果设置", "模块入口",aliases="快捷入口"),
        Item("oled_protect", "OLED 亮度保护", "仅阻止官方 OLED 亮度动作", "显示与亮度", note = "识别到原生亮度动作时生效，默认关闭"),
        Item("official_playback_probe", "官方播放接口诊断", "仅记录脱敏接口信息；独立于总开关", "诊断", note = "建议仅在排查时开启"),
        Item("download_limit_unlimit", "自定义下载数量限制", "原有下载设置", "下载", note = "修改后需要重新启动红果"),
        Item("download_limit_values", "下载限制数值", "单日集数、剧数及缓存剧数", "下载", Kind.LIMITS)
    )
    private data class Snapshot(val shortcuts:Map<String,String>,val drawer:Map<String,String>,val items:List<Item>,val visible:List<Item>)
    @Volatile private var snapshot:Snapshot?=null
    @Synchronized private fun snapshot():Snapshot {
        val shortcuts=MineMenuPolicy.shortcuts
        val drawer=MineMenuPolicy.drawer
        snapshot?.takeIf { it.shortcuts===shortcuts && it.drawer===drawer }?.let { return it }
        val all=buildItems()
        return Snapshot(shortcuts,drawer,all,buildVisible(all)).also { snapshot=it }
    }
    val items:List<Item> get()=snapshot().items
    val visibleItems:List<Item> get()=snapshot().visible
    /** Keep the former title searchable without changing persisted keys. */
    private val displayNames=mapOf(
        "system_media_playback" to "后台播放与系统媒体控制",
        "app_playback_mode" to "应用内持续播放模式",
        "continuity_protect_unknown_pause" to "防止自动暂停",
        "continuity_protect_unknown_stop" to "防止自动停止",
        "mini_fallback_bar" to "小窗不可用时切换为播放条",
        "native_swipe_delayed_release" to "滑动切集优化",
        SettingsKeys.MAX_QUALITY to "默认画质",
        "series_current_episode_label" to "选集/合集入口显示当前集数",
        "timeline_enabled" to "进度条时间显示",
        "top_zone" to "禁用顶部下滑手势",
        SettingsKeys.HIDE_SYSTEM_NAVIGATION to "隐藏系统导航条",
        "hide_mine_shortcuts" to "快捷入口管理",
        "hide_mine_drawer" to "侧边菜单管理",
        "video_longpress_settings" to "长按菜单添加 X红果设置",
        "notification_menu" to "通知栏快捷入口",
        "download_limit_unlimit" to "自定义下载数量上限",
        PlayerControlPolicy.MASTER to "自定义控件隐藏",
        AdCleanupPolicy.MASTER to "广告与推广总开关"
    )
    private fun renamed(item:Item):Item = displayNames[item.key]?.let { title->
        item.copy(title=title,aliases=listOf(item.aliases,item.title).filter { it.isNotBlank() }.joinToString(" "))
    } ?: item
    private fun buildItems():List<Item> = baseItems.flatMap { item ->
        if (item.key == PlayerControlPolicy.MASTER) listOf(item) + PlayerControlPolicy.options.map { option ->
            Item(option.key, if(option.key in SettingsCatalog.progressKeys) "隐藏"+option.scope.title+"进度条" else "隐藏" + option.item.label, PlayerControlPolicy.description(option.item), option.scope.title + " · " + option.item.group)
        } else if (item.key == AdCleanupPolicy.MASTER) listOf(item) + AdCleanupPolicy.Category.entries.map { category ->
            Item(category.key, "隐藏" + category.label, category.description, "广告清理")
        } + listOf(
            Item("mine_hide_banner", "隐藏我的页面推广横幅", "过滤已适配的快捷入口推广横幅；独立于普通快捷入口清理", "广告清理"),
            Item("mine_hide_gold", "隐藏我的页面金币入口", "仅隐藏我的页面金币入口，不控制悬浮金宝箱", "广告清理")
        ) else if (item.key == VideoMenuPolicy.MASTER) listOf(item) + VideoMenuPolicy.items.map { (id, label) ->
            Item(VideoMenuPolicy.key(id), "隐藏$label", "仅隐藏播放器菜单入口", "播放器 · 长按菜单")
        } else if (item.key == "mine_hide_following") listOf(item) + MineMenuPolicy.shortcuts
            .filterKeys { it !in MineMenuPolicy.legacyShortcuts && it !in AdCleanupPolicy.minePromotionKeys }.map { (key, label) ->
                Item(key, "隐藏$label", "独立清理快捷入口；修改后重启红果", "我的 · 快捷入口")
            } else if (item.key == "mine_hide_game_center") listOf(item) + MineMenuPolicy.drawer
            .filterKeys { it !in MineMenuPolicy.legacyDrawer }.map { (key, label) ->
                Item(key, "隐藏$label", "隐藏对应右侧菜单项", "我的 · 右侧菜单")
            } else listOf(item)
    }.distinctBy { it.key }.map(::renamed)
    private fun buildVisible(items:List<Item>):List<Item> = items.filter { it.key !in com.yagay.xhongguo.SettingsConsolidation.aliases && it.key!="vip_icon" }
        .map { item ->
            when {
                item.key in com.yagay.xhongguo.SettingsConsolidation.pairs -> item.copy(
                    title=item.title.removePrefix("隐藏").removeSuffix("按钮及其数字"),
                    summary="正常显示、仅隐藏数字或全部隐藏；数字合并渲染时不强拆",
                    kind=Kind.ACTION_VISIBILITY,aliases="隐藏 按钮 数量 数字")
                item.key=="default_speed" -> item.copy(kind=Kind.SPEED_MODE,summary="关闭或选择默认倍速")
                item.key=="download_limit_unlimit" -> item.copy(kind=Kind.DOWNLOAD_MODE,summary="启用状态和三个限制数值")
                item.key=="disable_shopping_mall" -> item.copy(summary="隐藏商城入口并阻止商城跳转；独立于导航总开关",aliases="底部导航 隐藏商城 首页功能")
                item.key==AdCleanupPolicy.Category.LIVE.key -> item.copy(summary="过滤刷剧直播；需开启广告清理总开关",aliases="内容过滤 直播")
                item.key==com.yagay.xhongguo.SettingsConsolidation.timer -> item.copy(aliases="定时关闭选项",summary="同时管理两种定时关闭菜单入口；原有任一选中即显示已选择")
                item.key==SettingsKeys.LEGACY_CLEAR_SCREEN -> item.copy(title="旧版整组清屏兼容",summary="保留原生整组隐藏，与独立清理同时生效")
                item.key==SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR -> item.copy(title="旧版全集工具栏兼容",summary="保留原生全集工具栏隐藏，与独立清理同时生效")
                item.key==SettingsKeys.LEGACY_HIDE_PROGRESS -> item.copy(title="隐藏所有视频进度条（兼容）",summary="保留旧版全局进度条隐藏；编辑单页进度条可改为独立选择")
                else -> item
            }
        }
    val speedOptions=com.yagay.xhongguo.SettingsRegistry.speedOptions.toFloatArray()
    val limitKeys=com.yagay.xhongguo.SettingsRegistry.downloadKeys
    fun defaults(item: Item): Map<String, Any> = when (item.kind) {
        Kind.SWITCH -> if(item.key in PlayerControlPolicy.authorGroups)
            com.yagay.xhongguo.SettingsConsolidation.booleanValues(item.key,false)
            else mapOf(item.key to SettingsCatalog.definition(item.key).defaultEnabled)
        Kind.ACTION_VISIBILITY -> com.yagay.xhongguo.SettingsConsolidation.modeValues(item.key,0)
        Kind.QUALITY_MODE -> com.yagay.xhongguo.QualityModePolicy.values(0)
        Kind.SPEED_MODE -> mapOf("default_speed" to com.yagay.xhongguo.SettingsRegistry.defaultBoolean("default_speed"),
            "default_speed_value" to com.yagay.xhongguo.SettingsRegistry.defaultFloat("default_speed_value"))
        Kind.DOWNLOAD_MODE -> limitKeys.associateWith(com.yagay.xhongguo.SettingsRegistry::defaultInt) +
            mapOf("download_limit_unlimit" to com.yagay.xhongguo.SettingsRegistry.defaultBoolean("download_limit_unlimit"))
        Kind.MODE -> com.yagay.xhongguo.AppPlaybackModePolicy.values(0)
        Kind.SPEED -> mapOf(item.key to com.yagay.xhongguo.SettingsRegistry.defaultFloat(item.key))
        Kind.DELAY,Kind.TIMELINE_PARAMETER,Kind.COLOR,Kind.CUSTOM_COLOR ->
            mapOf(item.key to com.yagay.xhongguo.SettingsRegistry.defaultInt(item.key))
        Kind.LIMITS -> limitKeys.associateWith(com.yagay.xhongguo.SettingsRegistry::defaultInt)
        else -> mapOf(item.key to com.yagay.xhongguo.SettingsRegistry.defaultInt(item.key))
    }
    fun search(query: String): List<Item> {
        val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return visibleItems.filter { item ->
            val all = "${item.title} ${item.summary} ${SettingsGroups.path(item)} ${SettingsCatalog.parent(item.page).title} ${item.group} ${item.aliases} ${item.key}"
            tokens.all { all.contains(it, ignoreCase = true) }
        }
    }
}
