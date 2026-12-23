package com.yagay.xhongguo.ui

import com.yagay.xhongguo.SurfaceAllowlist
import com.yagay.xhongguo.SettingsKeys
import com.yagay.xhongguo.SettingsFeaturePolicy

import com.yagay.xhongguo.SettingsCatalog
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.VideoMenuPolicy
import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.TimelinePreferences

/** UI-only schema. Existing configuration keys remain authoritative. */
internal object SettingsSchema {
    enum class Kind { CUSTOM_COLOR, SWITCH, MODE, SPEED, DELAY, LIMITS, THEME, DENSITY, COLOR, SPEED_MODE, DOWNLOAD_MODE, MINI_RATIO, MINI_AUDIO_THEME, QUALITY_MODE, TIMELINE_PARAMETER, PANEL_MODE, PANEL_PERCENT, PANEL_DENSITY, DOUBLE_TAP_MODE, VIDEO_FILL_MODE }
    data class Item(val key: String, val title: String, val summary: String, val group: String,
        val kind: Kind = Kind.SWITCH, val aliases: String = "", val note: String = "") {
        private val definition get()=com.yagay.xhongguo.SettingsRegistry.descriptor(key,true)?.catalog ?: SettingsCatalog.definition(key)
        val page get()=definition.page
        val parents get()=definition.parentKeys
    }
    private val baseItems = listOf(
        Item("master_on", "模块总开关", "控制红果内的功能；保留已保存的各项配置", "常用"),
        Item("system_media_playback", "系统媒体后台播放", "通过系统媒体卡片控制原播放器", "后台播放", note = "实验功能 · 原生生命周期可能限制播放"),
        Item("app_playback_mode", "应用内播放模式", "同一播放会话：纯音频、迷你播放条或视频小窗", "应用内播放", Kind.MODE, "小窗 后台 保活"),
        Item("continuity_protect_unknown_pause", "保护已确认的页面切换", "仅在原生页面切换已确认且属于当前播放会话时保护暂停；未知暂停、返回、切集及释放始终交给官方处理", "应用内播放", aliases="停止许可 暂停保护 通用兼容"),
        Item("continuity_protect_unknown_stop", "保护已确认的页面停止请求", "实验功能：仅保护已确认页面切换中的 stop 请求；未知停止、退出、释放和切集始终放行", "应用内播放", aliases="stop 停止保护"),
        Item("mini_fallback_bar","小窗失败时显示迷你播放条","视频宿主不可用时保持原会话，关闭则仅保留音频","应用内播放"),
        Item("mini_audio_bar_theme", "迷你播放条主题", "自动跟随红果主题、始终浅色或始终深色；仅影响迷你播放条", "应用内播放", Kind.MINI_AUDIO_THEME, "夜间模式 黑暗模式 颜色"),
        Item("mini_window_ratio", "小窗显示比例", "自动适配、固定 9:16 或裁剪填充（固定宿主支持裁剪）", "应用内播放", Kind.MINI_RATIO, "黑边 比例 裁剪 填充"),
        Item("audio_external_pause", "其他应用播放时暂停", "检测实际媒体音频", "其他应用音频", note = "需要系统框架作用域；首次启用后重启手机"),
        Item("audio_external_auto_resume", "其他应用停止播放后恢复", "仅恢复被外部媒体中断的原视频", "其他应用音频"),
        Item("audio_external_resume_delay_ms", "外部音频结束后的恢复延迟", "外部媒体停止后等待再恢复短剧", "其他应用音频", Kind.DELAY),
        Item("audio_call_pause", "通话时暂停", "检测铃声与通话", "通话"),
        Item("audio_call_auto_resume", "通话结束自动恢复", "同一视频才恢复", "通话"),
        Item("audio_focus_pause", "丢失焦点时暂停", "其他应用抢占音频焦点", "音频焦点"),
        Item("audio_focus_auto_resume", "恢复焦点后播放", "仅临时焦点中断", "音频焦点"),
        Item("audio_focus_pause_duck", "音频闪避时暂停播放", "系统请求降低音量时改为暂停", "音频焦点"),
        Item(SettingsKeys.MAX_QUALITY, "画质设置", "播放画质策略与最高下载画质分别设置，互不影响。", "播放", Kind.QUALITY_MODE, "清晰度 预加载 缓存 下载 最高下载画质 1080P 2K 4K 8K download_max_quality"),
        Item(com.yagay.xhongguo.VideoFillPolicy.PORTRAIT,"竖屏画面比例","原始比例、仅不支持官方横屏全屏时拉伸、裁剪全屏（保持比例）；横屏能力未知时保留官方比例","播放",Kind.VIDEO_FILL_MODE,"宽高比 黑边 拉伸 裁剪"),
        Item(com.yagay.xhongguo.VideoFillPolicy.LANDSCAPE,"横屏画面比例","原始比例、拉伸全屏（不裁剪）、裁剪全屏（保持比例）；仅横屏正常播放","播放",Kind.VIDEO_FILL_MODE,"宽高比 黑边 拉伸 裁剪"),
        Item("native_swipe_delayed_release", "原生延迟释放播放器", "仅在前台滑动中启用官方待释放机制，降低切集主线程压力；可能短时增加资源占用", "播放", aliases = "滑动 卡顿 预解码 延迟释放"),
        Item("default_speed", "默认播放倍速", "为短剧设置默认倍速", "播放"),
        Item("default_speed_value", "播放倍速", "选择具体倍速", "播放", Kind.SPEED),
        Item("series_current_episode_label", "选集入口显示当前集数", "将底部“选集/合集”改为“第12集”等当前集数，保留总集数和点击功能", "播放器界面", aliases = "全集播放 底部选集 当前集数"),
        Item("timeline_enabled", "播放时间显示", "当前时间 / 总时长；保留原生进度条，自动横向避让", "播放时间"),
        *TimelinePreferences.specs.map { Item(it.key,it.title,it.summary,"播放时间",Kind.TIMELINE_PARAMETER) }.toTypedArray(),
        Item("timeline_home", "首页刷剧显示时间", "在首页视频进度条显示时间", "播放时间"),
        Item("timeline_series", "全集及合集显示时间", "在全集或独立合集播放页显示时间", "播放时间"),
        Item(com.yagay.xhongguo.VideoGesturePolicy.PORTRAIT,"竖屏双击行为","选择竖屏视频双击时的唯一动作","手势",Kind.DOUBLE_TAP_MODE,"双击 点赞 控件 评论 播放 暂停"),
        Item(com.yagay.xhongguo.VideoGesturePolicy.LANDSCAPE,"横屏双击行为","选择横屏视频双击时的唯一动作","手势",Kind.DOUBLE_TAP_MODE,"双击 点赞 控件 评论 播放 暂停"),
        Item("landscape_reverse_rotation","横屏自动反向旋转","仅官方横屏播放页面，忽略系统旋转锁；不自动进入竖屏","手势"),
        Item(com.yagay.xhongguo.VideoGesturePolicy.MENU,"官方长按菜单入口","加入显示／隐藏控件；不增加独立悬浮图标","手势"),
        Item("pull_refresh", "禁用首页下拉刷新", "关闭刷新手势与提示", "手势", aliases="禁用下拉刷新"),
        Item("top_zone", "拦截顶部下滑", "拦截顶部区域下滑手势", "手势"),
        Item("status_bar", "隐藏状态栏", "沉浸显示", "沉浸显示"),
        Item(SettingsKeys.HIDE_SYSTEM_NAVIGATION, "隐藏底部小白条", "仅手势导航有效", "沉浸显示"),
        Item(SettingsKeys.LEGACY_CLEAR_SCREEN, "原有整组清屏", "保留原有清屏行为；启用时独立清理暂让位", "原有清屏模式"),
        Item(SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR, "隐藏选集相关控件", "原有联播页面整组隐藏", "原有清屏模式"),
        Item(SettingsKeys.LEGACY_HIDE_PROGRESS, "全局隐藏视频进度条", "原有进度条清理；独立模式可按页面选择", "原有清屏模式"),
        Item("restore_controls_pause", "暂停时临时恢复控件", "暂停时恢复适用控件；搜同款热点等独立过滤不恢复", "原有清屏模式"),
        Item(PlayerControlPolicy.MASTER, "独立控件清理", "按播放页面单独选择；不改变底部导航，旧版清屏规则单独管理", "独立清理"),
        Item(PlayerControlPolicy.NAVIGATION_MASTER,"自定义底部导航隐藏","独立控制首页、剧场、我的入口与消息红点；商城开关单独生效","底部导航"),
        Item("bottom_navigation_allowlist_mode","底部导航白名单模式","默认关闭。开启后仅保留勾选的首页、剧场、我的入口；至少保留一个入口，商城仍由独立开关控制","底部导航"),
        Item("disable_shopping_mall", "禁用商城", "隐藏商城入口，保留剧场", "底部导航"),
        Item("hide_mine_shortcuts", "隐藏我的快捷入口", "逐项选择隐藏内容；修改后重启红果", "我的 · 快捷入口"),
        Item("mine_hide_benefits", "隐藏福利", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_orders", "隐藏订单", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_messages", "隐藏消息", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_games", "隐藏游戏", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item("mine_hide_following", "隐藏追更", "隐藏对应快捷入口", "我的 · 快捷入口"),
        Item(com.yagay.xhongguo.OfficialSettingsCleanupPolicy.MASTER,"隐藏官方设置内的选项","先打开红果官方设置以发现原生选项，再逐项选择；不隐藏设置页面，重新进入设置生效","我的 · 设置页面清理"),
        Item("hide_mine_drawer", "清理右侧菜单", "按原生业务身份过滤完整菜单项；重新打开菜单，必要时重启红果；保护及隐私入口保留", "我的 · 右侧菜单"),
        Item("mine_hide_creator", "隐藏创作者中心", "隐藏对应右侧菜单项", "我的 · 右侧菜单"),
        Item("mine_hide_wallet", "隐藏我的钱包", "隐藏对应右侧菜单项", "我的 · 右侧菜单"),
        Item("mine_hide_membership", "隐藏会员中心", "隐藏对应右侧菜单项", "我的 · 右侧菜单"),
        Item("mine_hide_game_center", "隐藏游戏中心", "同时过滤首页三横线菜单的游戏分区和我的右侧菜单游戏中心，重新打开菜单生效", "我的 · 右侧菜单"),
        *com.yagay.xhongguo.DanmakuMenuPolicy.options.map { (key,title) -> Item(key,title,"仅控制点击弹幕后出现的操作菜单，不隐藏弹幕","播放器 · 弹幕菜单",note="7.4.2.32 原生合同，效果待验证") }.toTypedArray(),
        Item(VideoMenuPolicy.MASTER, "清理播放器长按菜单", "独立隐藏原生菜单项；不改变播放设置", "播放器 · 长按菜单"),
        Item(VideoMenuPolicy.ALLOWLIST, "长按菜单白名单模式", "关闭：原有勾选隐藏；开启：勾选项改为允许显示，未选中和新增项隐藏。保持原有动态扫描与设置记录", "播放器 · 长按菜单"),
        Item("vip_unlock", "VIP 历史兼容设置", "历史配置；当前版本效果尚未确认", "账号与会员", note = "历史兼容功能"),
        Item("vip_icon", "显示 VIP 图标", "保留 main 原有配置；原版未实现独立图标 Hook", "账号与会员", note = "仅保存设置，暂无独立显示效果"),
        Item(AdCleanupPolicy.MASTER, "广告清理总开关", "统一管理已适配广告；关闭后保留各分类选择，建议重启红果", "广告清理"),
        Item("ui_theme", "主题", "浅色、深色、纯黑或跟随系统", "外观", Kind.THEME),
        Item("ui_density", "界面密度", "标准或紧凑", "外观", Kind.DENSITY),
        Item("ui_color", "主题颜色", "预设配色、系统取色或自定义颜色", "外观", Kind.COLOR),
        Item("ui_custom_rgb", "自定义主题颜色", "输入 HEX 色值，保存后自动应用自定义主题", "外观", Kind.CUSTOM_COLOR),
        Item(SettingsKeys.BLOCK_HOST_HOTFIX, "禁止官方热更新", "阻止红果 Reparo 补丁初始化和远程拉取，可能错过紧急修复。保留资源更新和手动升级。", "红果功能", note = "修改后请彻底重启红果", aliases = "热修复 热补丁 Reparo 禁止热更新"),
        Item("notification_menu", "通知栏快捷菜单", "提供启停模块、打开设置及重启红果操作；需要红果通知权限", "模块入口",aliases="快捷入口"),
        Item("video_longpress_settings", "视频长按菜单入口", "在原生视频长按菜单末尾添加模块设置入口", "模块入口",aliases="快捷入口"),
        Item(com.yagay.xhongguo.PanelPreferences.MODE,"面板显示方式","底部、居中或全屏","模块入口",Kind.PANEL_MODE),
        Item(com.yagay.xhongguo.PanelPreferences.HEIGHT,"默认面板高度","30%～100%；全屏模式固定100%","模块入口",Kind.PANEL_PERCENT),
        Item(com.yagay.xhongguo.PanelPreferences.DIM,"背景遮罩","0%～80%","模块入口",Kind.PANEL_PERCENT),
        Item(com.yagay.xhongguo.PanelPreferences.DENSITY,"面板界面密度","仅影响红果内设置","模块入口",Kind.PANEL_DENSITY),
        Item(com.yagay.xhongguo.PanelPreferences.DRAG,"允许拖动调整高度","拖动顶部横条；全屏模式除外","模块入口"),
        Item(com.yagay.xhongguo.PanelPreferences.REMEMBER,"记住上次面板高度","关闭后每次使用默认高度","模块入口"),
        Item(com.yagay.xhongguo.PanelPreferences.OUTSIDE,"点击外部关闭","点击面板以外的区域关闭","模块入口"),
        Item(com.yagay.xhongguo.PanelPreferences.POSITION,"记住上次浏览位置","恢复上次分类及滚动位置","模块入口"),
        Item(com.yagay.xhongguo.PanelPreferences.STATUS,"显示功能兼容状态","在工具区显示版本兼容入口","模块入口"),
        Item("oled_protect", "禁止红果自动调整亮度", "拦截已识别的官方亮度指令，不是防烧屏功能", "显示与亮度", note = "识别到原生亮度动作时生效，默认关闭"),
        Item("official_playback_probe", "官方播放接口诊断", "仅记录脱敏接口信息；独立于总开关", "诊断", note = "建议仅在排查时开启"),
        Item(SettingsKeys.DOWNLOAD_MAX_QUALITY, "最高下载画质", "优先选择官方提供的最高可下载画质；关闭后使用官方默认选择，不影响在线播放。", "下载", aliases = "下载 清晰度 1080P 2K 4K 8K 缓存"),
        Item("download_limit_unlimit", "自定义下载数量限制", "原有下载设置", "下载", note = "修改后需要重新启动红果"),
        Item("download_limit_values", "下载限制数值", "单日集数、剧数及缓存剧数", "下载", Kind.LIMITS)
    )
    private data class Snapshot(val shortcuts:Map<String,String>,val drawer:Map<String,String>,val home:Map<String,String>,val official:Map<String,String>,val video:Map<String,String>,val items:List<Item>,val visible:List<Item>)
    @Volatile private var snapshot:Snapshot?=null
    @Synchronized private fun snapshot():Snapshot {
        val shortcuts=MineMenuPolicy.shortcuts
        val drawer=MineMenuPolicy.drawer
        val home=com.yagay.xhongguo.HomeCategoryPolicy.discovered
        val official=com.yagay.xhongguo.OfficialSettingsCleanupPolicy.discovered
        val video=VideoMenuPolicy.discovered
        snapshot?.takeIf { it.shortcuts===shortcuts && it.drawer===drawer && it.home===home && it.official===official && it.video===video }?.let { return it }
        val all=buildItems()
        return Snapshot(shortcuts,drawer,home,official,video,all,buildVisible(all)).also { snapshot=it }
    }
    val items:List<Item> get()=snapshot().items
    val visibleItems:List<Item> get()=visibleItems { false }
    private val blacklistMasters=mapOf(
        VideoMenuPolicy.MASTER to SurfaceAllowlist.Region.VIDEO,
        PlayerControlPolicy.NAVIGATION_MASTER to SurfaceAllowlist.Region.BOTTOM,
        "hide_mine_shortcuts" to SurfaceAllowlist.Region.SHORTCUTS,
        "hide_mine_drawer" to SurfaceAllowlist.Region.DRAWER
    )
    private fun blacklistRegion(key:String)=blacklistMasters[key] ?:
        SurfaceAllowlist.region(SurfaceAllowlist.key(key)) ?:
        SurfaceAllowlist.Region.VIDEO.takeIf { key in VideoMenuPolicy.keys }
    /** Project only the active list. Keep old snapshots, dynamic IDs and user selections intact. */
    fun visibleItems(isWhitelist:(String)->Boolean):List<Item> {
        val active=SurfaceAllowlist.modes.filterTo(hashSetOf(),isWhitelist)
        return snapshot().visible.filter { item->
            val key=item.key
            when {
                key in SurfaceAllowlist.modes -> true
                key.startsWith(SurfaceAllowlist.PREFIX) -> SurfaceAllowlist.region(key)?.mode in active
                else -> blacklistRegion(key)?.mode !in active
            }
        }
    }
    fun modeKey(key:String,isWhitelist:(String)->Boolean):String {
        val canonical=presentationKey(SurfaceAllowlist.legacy(key))
        val allow=SurfaceAllowlist.key(canonical)
        val region=SurfaceAllowlist.region(allow) ?:return canonical
        return if(isWhitelist(region.mode))allow else canonical
    }
    fun blacklistEditActive(key:String,isWhitelist:(String)->Boolean)=
        blacklistRegion(key)?.mode?.let { !isWhitelist(it) } ?: true
    /** Keep the former title searchable without changing persisted keys. */
    private val displayNames=mapOf(
        "system_media_playback" to "后台播放与系统媒体控制",
        "app_playback_mode" to "应用内持续播放模式",
        "continuity_protect_unknown_pause" to "保护已确认的页面切换",
        "continuity_protect_unknown_stop" to "保护已确认的页面停止请求",
        "mini_fallback_bar" to "小窗不可用时切换为播放条",
        "native_swipe_delayed_release" to "滑动时延迟释放播放器",
        SettingsKeys.MAX_QUALITY to "画质设置",
        "series_current_episode_label" to "选集/合集入口显示当前集数",
        "timeline_enabled" to "显示播放时间与总时长",
        "top_zone" to "禁用红果顶部区域下滑",
        SettingsKeys.HIDE_SYSTEM_NAVIGATION to "隐藏底部手势提示条",
        "hide_mine_shortcuts" to "我的快捷入口清理",
        "hide_mine_drawer" to "我的侧边菜单清理",
        "video_longpress_settings" to "长按菜单添加 X红果设置",
        "notification_menu" to "通知栏模块快捷操作",
        "download_limit_unlimit" to "自定义下载数量上限",
        PlayerControlPolicy.MASTER to "播放器控件清理总开关",
        AdCleanupPolicy.MASTER to "广告与内容过滤总开关"
    )
    private fun renamed(item:Item):Item = displayNames[item.key]?.let { title->
        item.copy(title=title,aliases=listOf(item.aliases,item.title,SettingsFeaturePolicy.previousTitle(item.key)).filter { it.isNotBlank() }.joinToString(" "))
    } ?: item
    private fun ordinaryItems():List<Item> = baseItems.flatMap { item ->
        if (item.key == PlayerControlPolicy.MASTER) listOf(item) + PlayerControlPolicy.options.map { option ->
            Item(option.key, if(option.key in SettingsCatalog.progressKeys) "隐藏"+option.scope.title+"进度条" else "隐藏" + option.item.label, PlayerControlPolicy.description(option.item), option.scope.title + " · " + option.item.group)
        } + com.yagay.xhongguo.HomeCategoryPolicy.discovered.map { (key,label)->
            Item(key,"隐藏"+label,"动态发现的原生首页分类，按业务类型匹配；重新进入首页生效","首页刷剧 · 顶部控件")
        } else if (item.key == AdCleanupPolicy.MASTER) listOf(item) + AdCleanupPolicy.Category.entries.map { category ->
            Item(category.key, "隐藏" + category.label, category.description, "广告清理")
        } + listOf(
            Item("mine_hide_banner", "隐藏我的页面推广横幅", "过滤已适配的快捷入口推广横幅；独立于普通快捷入口清理", "广告清理"),
            Item("mine_hide_gold", "隐藏我的页面金币入口", "仅隐藏我的页面金币入口，不控制悬浮金宝箱", "广告清理")
        ) else if (item.key == VideoMenuPolicy.MASTER) listOf(item) + VideoMenuPolicy.items.map { (id, label) ->
            Item(VideoMenuPolicy.key(id), label, "黑名单模式：勾选后隐藏此项", "播放器 · 长按菜单")
        } + VideoMenuPolicy.discovered.map { (key,id)->
            Item(key,id,"按已确认的原生标识管理；重新打开菜单后检查效果","播放器 · 长按菜单",aliases="新发现 原生标识")
        } else if (item.key == "mine_hide_following") listOf(item) + MineMenuPolicy.shortcuts
            .filterKeys { it !in MineMenuPolicy.legacyShortcuts && it !in AdCleanupPolicy.minePromotionKeys }.map { (key, label) ->
                Item(key, "隐藏$label", "独立清理快捷入口；修改后重启红果", "我的 · 快捷入口")
            } else if (item.key==com.yagay.xhongguo.OfficialSettingsCleanupPolicy.MASTER) listOf(item)+
                com.yagay.xhongguo.OfficialSettingsCleanupPolicy.discovered.map { (key,label)->
                    Item(key,"隐藏"+label,"按原生设置业务 ID 从 KMP 显示列表移除整项；不改变原有设置值，重新进入设置生效","我的 · 设置页面清理")
                }
            else if (item.key == "mine_hide_game_center") listOf(item) + MineMenuPolicy.drawer
            .filterKeys { it !in MineMenuPolicy.legacyDrawer }.map { (key, label) ->
                Item(key, "隐藏$label", "隐藏对应右侧菜单项", "我的 · 右侧菜单")
            } else listOf(item)
    }.distinctBy { it.key }.map(::renamed)
    private fun buildItems():List<Item> {
        val ordinary=ordinaryItems()
        val modes=SurfaceAllowlist.Region.entries.map { region ->
            val semantics="关闭：黑名单，勾选后隐藏。开启：白名单，只显示勾选项。"
            val note=when(region) {
                SurfaceAllowlist.Region.BOTTOM -> "至少保留一个导航入口；商城独立设置。"
                SurfaceAllowlist.Region.DRAWER -> "保留设置、账号与隐私等必要项。"
                SurfaceAllowlist.Region.TOP -> "至少保留一个首页分类。"
                SurfaceAllowlist.Region.RIGHT,SurfaceAllowlist.Region.EXTRAS -> "刷剧和全集共用模式，各页选择独立。"
                else -> ""
            }
            Item(region.mode,region.title+" · 白名单模式",semantics+note,region.title,aliases="黑名单 筛选模式 仅显示允许项")
        }
        val choices=ordinary.mapNotNull { item->
            val key=SurfaceAllowlist.key(item.key)
            val region=SurfaceAllowlist.region(key) ?:return@mapNotNull null
            val label=MineMenuPolicy.drawer[item.key] ?: item.title.removePrefix("隐藏")
            if(region==SurfaceAllowlist.Region.DRAWER && label in MineMenuPolicy.protectedDrawer)return@mapNotNull null
            item.copy(key=key,title="允许显示："+label,summary=if(VideoMenuPolicy.isDynamic(item.key))"新发现项默认显示；取消勾选才隐藏" else "白名单模式：只有勾选才显示",group=region.title,note="")
        }
        return (ordinary.filterNot { it.key in SurfaceAllowlist.modes }+modes+choices).distinctBy { it.key }
    }
    private fun buildVisible(items:List<Item>):List<Item> = items.filter {
        it.key !in com.yagay.xhongguo.SettingsConsolidation.aliases && it.key!="vip_icon" && it.key!=SettingsKeys.DOWNLOAD_MAX_QUALITY &&
            (it.key !in MineMenuPolicy.drawer || MineMenuPolicy.token(it.key)!=null)
    }
        .map { item ->
            when {
                item.key in PlayerControlPolicy.rightKeys -> item.copy(aliases="隐藏 图标 数字 文字")
                item.key=="default_speed" -> item.copy(kind=Kind.SPEED_MODE,summary="跟随官方、默认或锁定自定义倍速（0.25×–4.00×，实验性最高10×）")
                item.key=="download_limit_unlimit" -> item.copy(kind=Kind.DOWNLOAD_MODE,summary="修改客户端本地下载数量配置；不代表服务端权限变化")
                item.key=="disable_shopping_mall" -> item.copy(summary="隐藏商城入口并阻止商城跳转；独立于导航总开关",aliases="底部导航 隐藏商城 首页功能")
                item.key==AdCleanupPolicy.Category.LIVE.key -> item.copy(title="过滤刷剧列表中的直播",summary="仅过滤已适配的刷剧直播数据；纯直播页保守放行",aliases="内容过滤 直播 隐藏刷剧直播")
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
        Kind.SWITCH -> if(item.key==com.yagay.xhongguo.SettingsConsolidation.MALL || item.key==com.yagay.xhongguo.SettingsConsolidation.timer)
            com.yagay.xhongguo.SettingsConsolidation.booleanValues(item.key,SettingsCatalog.definition(item.key).defaultEnabled)
            else mapOf(item.key to SettingsCatalog.definition(item.key).defaultEnabled)
        Kind.QUALITY_MODE -> com.yagay.xhongguo.QualityModePolicy.values(0) +
            mapOf(SettingsKeys.DOWNLOAD_MAX_QUALITY to SettingsCatalog.definition(SettingsKeys.DOWNLOAD_MAX_QUALITY).defaultEnabled)
        Kind.DOUBLE_TAP_MODE -> com.yagay.xhongguo.VideoGesturePolicy.values(item.key,0)
        Kind.SPEED_MODE -> mapOf("default_speed" to com.yagay.xhongguo.SettingsRegistry.defaultBoolean("default_speed"),
            "default_speed_value" to com.yagay.xhongguo.SettingsRegistry.defaultFloat("default_speed_value"),
             com.yagay.xhongguo.PlaybackSpeedPolicy.LOCK to com.yagay.xhongguo.SettingsRegistry.defaultBoolean(com.yagay.xhongguo.PlaybackSpeedPolicy.LOCK),
             com.yagay.xhongguo.PlaybackSpeedPolicy.EXPERIMENTAL to false)
        Kind.DOWNLOAD_MODE -> limitKeys.associateWith(com.yagay.xhongguo.SettingsRegistry::defaultInt) +
            mapOf("download_limit_unlimit" to com.yagay.xhongguo.SettingsRegistry.defaultBoolean("download_limit_unlimit"))
        Kind.MODE -> com.yagay.xhongguo.AppPlaybackModePolicy.values(0)
        Kind.SPEED -> mapOf(item.key to com.yagay.xhongguo.SettingsRegistry.defaultFloat(item.key))
        Kind.DELAY,Kind.TIMELINE_PARAMETER,Kind.COLOR,Kind.CUSTOM_COLOR ->
            mapOf(item.key to com.yagay.xhongguo.SettingsRegistry.defaultInt(item.key))
        Kind.LIMITS -> limitKeys.associateWith(com.yagay.xhongguo.SettingsRegistry::defaultInt)
        else -> mapOf(item.key to com.yagay.xhongguo.SettingsRegistry.defaultInt(item.key))
    }
    // Presentation only: do not alias the actual download preference to playback.
    fun presentationKey(key:String)=if(key==SettingsKeys.DOWNLOAD_MAX_QUALITY)SettingsKeys.MAX_QUALITY else com.yagay.xhongguo.SettingsConsolidation.primary(key)
    /** Reset composite rows once, never let obsolete aliases override their canonical defaults. */
    fun resetValues(items:List<Item>):Map<String,Any> {
        val byKey=snapshot().visible.associateBy { it.key }
        return items.mapNotNull { byKey[presentationKey(it.key)] }
            .distinctBy { it.key }.flatMap { defaults(it).entries }.associate { it.key to it.value }
    }
    fun search(query: String,items:List<Item> = visibleItems): List<Item> {
        val tokens = query.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        return items.filter { item ->
            val all = "${item.title} ${item.summary} ${SettingsGroups.path(item)} ${SettingsCatalog.parent(item.page).title} ${item.group} ${item.aliases} ${SettingsFeaturePolicy.previousTitle(item.key)} ${item.key}"
            tokens.all { all.contains(it, ignoreCase = true) }
        }
    }
}
