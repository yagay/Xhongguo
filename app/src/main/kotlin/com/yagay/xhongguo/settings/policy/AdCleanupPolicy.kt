package com.yagay.xhongguo

/** Single source of truth for settings UI, persisted preferences and ad hook routing.
 * Existing hide_all_ads preferences keep their previous behavior after upgrade.
 * Categories describe implemented routes, not a promise of complete coverage. */
internal object AdCleanupPolicy {
    const val MASTER = "hide_all_ads"
    enum class Category(val key: String, val label: String, val description: String, val defaultOn:Boolean = true) {
        MINI_GAME("ad_hide_mini_game", "小游戏推荐", "过滤刷剧列表中的小游戏和“点击进入游戏”直玩卡片，保留游戏中心入口", false),
        GAME_LIVE("ad_hide_game_live", "游戏直播广告", "关闭 Windmill 游戏直播推荐和请求", false),
        SPLASH("ad_hide_splash", "开屏广告", "在开屏展示判断、页面启动前拦截", false),
        LANDING("ad_hide_landing", "广告落地页", "阻止广告表单、下载引导及广告落地页启动", false),
        IMMERSIVE("ad_hide_immersive", "沉浸式广告页", "阻止已识别的全屏广告页启动", false),
        REWARD_LINK("ad_hide_reward_link", "激励广告跳转", "仅阻止创意页和网页跳转，不影响奖励判定", false),
        COMMENT_PROMO("ad_hide_comment_promo", "评论区活动推广", "仅过滤已识别的活动和奖励栏，保留普通评论和榜单", false),
        PUGC("ad_hide_pugc", "个人上传视频", "过滤刷剧列表中的用户投稿模型", false),
        TYPES("ad_hide_types", "指定视频类型", "长按设置类型编号，多个编号用逗号分隔", false),
        TAGS("ad_hide_tags", "指定题材推荐", "长按设置标签，按官方分类名称完整匹配", false),
        FEED("ad_hide_feed", "刷剧信息流广告", "拦截 FeedDraw 请求、队列和分发，过滤已识别的推广卡片"),
        LIVE("ad_hide_live_feed", "刷剧直播", "转换前过滤原生直播数据，首次加载、刷新及加载更多兜底；纯直播页保守放行"),
        STORY("ad_hide_story", "剧情插入广告", "拦截已适配的剧情广告插入接口"),
        PAUSE("ad_hide_pause", "暂停广告", "暂停广告资格、请求条件及展示"),
        END("ad_hide_end", "片尾广告", "片尾广告事件和展示图层"),
        ICON("ad_hide_icon", "播放器广告图标", "广告图标事件和展示图层"),
        MOTION("ad_hide_motion", "漫剧插片广告", "漫画短剧广告启用及展示条件"),
        COIN("ad_hide_coin", "悬浮金币 / 金宝箱", "金币挂件及金宝箱启用条件，不含我的页面金币入口"),
        PENDANT("ad_hide_pendant", "悬浮推广挂件", "原生推广挂件事件"),
        RED_PACKET("ad_hide_red_packet", "红包推广组件", "过滤红包数据并拦截专用组件绑定"),
        BOTTOM_PROMO("ad_hide_bottom_commerce_promo", "底栏电商促销", "隐藏原生底栏消费券等电商气泡，不影响导航、消息红点或剧场顶部提示"),
        PENDANT_COUPON("ad_hide_pendant_coupon", "悬浮消费券提示", "只隐藏金币挂件旁的消费券推广提示，保留普通领奖反馈"),
        MINE_CAROUSEL("ad_hide_mine_carousel", "我的顶部活动轮播", "过滤带原生活动和素材标识的轮播项；保留其他横幅及账号、历史和收藏"),
        MINE("ad_hide_mine", "我的页面广告", "已识别的广告卡片和广告容器")
    }
    val defaults = Category.entries.filter { it.defaultOn }.map { it.key }.toSet()
    const val TYPE_PREFIX = "ad_rule_type_"
    const val TAG_PREFIX = "ad_rule_tag_"
    private val rule = Regex("ad_rule_(type_[0-9]{1,8}|tag_[\\p{L}\\p{N}_· -]{1,32})")
    fun isRule(key:String) = key.length <= 48 && rule.matches(key)
    val keys: Set<String> = Category.entries.map { it.key }.toSet()
    // Existing personal-page promo controls keep their original keys and opt-in defaults.
    val minePromotionKeys = linkedSetOf("mine_hide_banner", "mine_hide_gold")
    fun isAdSetting(key: String): Boolean = key == MASTER || key in keys || key in minePromotionKeys
    fun isChild(key: String): Boolean = key in keys || key in minePromotionKeys
    fun selected(read: (String, Boolean) -> Boolean): Set<Category> =
        Category.entries.filter { read(it.key, it.defaultOn) }.toSet()
    fun enabled(masterOn: Boolean, adsOn: Boolean, selected: Set<Category>, category: Category): Boolean =
        masterOn && adsOn && category in selected
    fun parent(key: String): String? = MASTER.takeIf { isChild(key) }
}
