package com.yagay.xhongguo

/** Single source of truth for settings UI, persisted preferences and ad hook routing.
 * Existing hide_all_ads preferences keep their previous behavior after upgrade.
 * Categories describe implemented routes, not a promise of complete coverage. */
internal object AdCleanupPolicy {
    const val MASTER = "hide_all_ads"
    enum class Category(val key: String, val label: String, val description: String) {
        FEED("ad_hide_feed", "刷剧信息流广告", "原生 FeedDraw 广告请求、队列及分发；其他推荐流推广暂未覆盖"),
        LIVE("ad_hide_live_feed", "刷剧直播", "转换前过滤原生直播数据，首次加载、刷新及加载更多兜底；纯直播页保守放行"),
        STORY("ad_hide_story", "剧情插入广告", "拦截已适配的剧情广告插入接口"),
        PAUSE("ad_hide_pause", "暂停广告", "暂停广告资格、请求条件及展示"),
        END("ad_hide_end", "片尾广告", "片尾广告事件和展示图层"),
        ICON("ad_hide_icon", "播放器广告图标", "广告图标事件和展示图层"),
        MOTION("ad_hide_motion", "漫剧插片广告", "漫画短剧广告启用及展示条件"),
        COIN("ad_hide_coin", "悬浮金币 / 金宝箱", "金币挂件及金宝箱启用条件，不含我的页面金币入口"),
        PENDANT("ad_hide_pendant", "悬浮推广挂件", "原生推广挂件事件"),
        RED_PACKET("ad_hide_red_packet", "红包推广组件", "原生视频红包组件"),
        BOTTOM_PROMO("ad_hide_bottom_commerce_promo", "底栏电商促销", "隐藏原生底栏消费券等电商气泡，不影响导航、消息红点或剧场顶部提示"),
        PENDANT_COUPON("ad_hide_pendant_coupon", "悬浮消费券提示", "只隐藏金币挂件旁的消费券推广提示，保留普通领奖反馈"),
        MINE_CAROUSEL("ad_hide_mine_carousel", "我的顶部活动轮播", "过滤带原生活动和素材标识的轮播项；保留其他横幅及账号、历史和收藏"),
        MINE("ad_hide_mine", "我的页面广告", "已识别的广告卡片和广告容器")
    }
    val keys: Set<String> = Category.entries.map { it.key }.toSet()
    // Existing personal-page promo controls keep their original keys and opt-in defaults.
    val minePromotionKeys = linkedSetOf("mine_hide_banner", "mine_hide_gold")
    fun isAdSetting(key: String): Boolean = key == MASTER || key in keys || key in minePromotionKeys
    fun isChild(key: String): Boolean = key in keys || key in minePromotionKeys
    fun selected(read: (String, Boolean) -> Boolean): Set<Category> =
        Category.entries.filter { read(it.key, true) }.toSet()
    fun enabled(masterOn: Boolean, adsOn: Boolean, selected: Set<Category>, category: Category): Boolean =
        masterOn && adsOn && category in selected
    fun parent(key: String): String? = MASTER.takeIf { isChild(key) }
}
