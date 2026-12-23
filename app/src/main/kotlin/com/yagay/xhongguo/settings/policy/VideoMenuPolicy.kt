package com.yagay.xhongguo

/** Verified MoreItemKey names from CN 7.4.2.32; all options are opt-in. */
internal object VideoMenuPolicy {
    const val MASTER = "hide_video_menu_items"
    val protectedAllowlist=setOf("REPORT","SUPPORT_LISTEN_EXIT")
    const val ALLOWLIST = "video_menu_allowlist_mode"
    val items = linkedMapOf(
        "DANMAKU" to "弹幕",
        "DANMAKU_OPTION" to "弹幕设置",
        "DOWNLOAD" to "下载到本地",
        "FONT_SCALE" to "字体大小",
        "VIDEO_ASPECT_RATIO" to "画幅设置",
        "SCREEN_MIRROR" to "投屏",
        "SCHEDULED_STOP" to "定时关闭",
        "SEARCH_PRODUCT" to "识图找同款",
        "FLOATING_WINDOW" to "小窗播放",
        "REPORT" to "举报",
        "CLEAR_SCREEN" to "清屏",
        "DISLIKE" to "不感兴趣",
        "DISPLAY_SETTINGS" to "显示设置",
        "FILL_SCREEN" to "铺满屏幕",
        "LANDING_MUTE" to "进入静音",
        "LISTEN_MODE" to "听剧模式",
        "MUTE" to "静音",
        "ONE_CLICK_PUBLISH" to "一键发布",
        "RESOLUTION" to "画质",
        "SCHEDULED_STOP_OPTION" to "定时关闭选项",
        "SHARE" to "分享",
        "SPEED" to "倍速",
        "SUPPORT_LISTEN_EXIT" to "退出听剧"
    )
    fun key(id: String): String = "video_menu_hide_" + id.lowercase(java.util.Locale.ROOT)
    val keys = items.keys.map(::key).toSet()
    fun selected(read: (String) -> Boolean): Set<String> =
        if (!read(MASTER)) emptySet() else items.keys.filter { read(key(it)) }.toSet()
    fun hide(id: String?, selected: Set<String>): Boolean =
        id != null && id in items && id in selected
}
