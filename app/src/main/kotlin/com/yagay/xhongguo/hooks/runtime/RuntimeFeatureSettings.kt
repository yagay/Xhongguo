package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.SettingsKeys

/** Atomically published read model for hot-path settings. */
internal data class RuntimeFeatureSettings(
    val master:Boolean,
    val status:Boolean,
    val controls:Boolean,
    val longPress:Boolean,
    val player:Boolean,
    val ads:Boolean,
    val vip:Boolean,
    val vipIcon:Boolean,
    val mineShortcuts:Boolean,
    val refresh:Boolean,
    val topZone:Boolean,
    val navBar:Boolean,
    val progress:Boolean,
    val restorePause:Boolean,
    val maxQuality:Boolean,
    val defaultSpeedOn:Boolean,
    val notification:Boolean,
    val downloadUnlimited:Boolean,
    val shoppingMall:Boolean,
    val speed:Float,
    val doubleTap:Boolean,
    val oled:Boolean,
    val dailyEpisode:Int,
    val dailySeries:Int,
    val totalSeries:Int,
    val doubleTapReveal:Boolean=false,
    val menuReveal:Boolean=true,
    val lockSpeed:Boolean=true,
    val portraitDoubleComment:Boolean=false,
    val landscapeDoubleComment:Boolean=false,
    val landscapeReverse:Boolean=false,
    val portraitFill:Int=0,
    val landscapeFill:Int=0,
    val hideMineBadge:Boolean=false,
    val portraitDoubleTapMode:Int=0,
    val landscapeDoubleTapMode:Int=0,
    val downloadMaxQuality:Boolean=true
) {
    companion object {
        fun read(values:Map<String,*>):RuntimeFeatureSettings = read(RuntimeSettingsValues(values))
        fun read(prefs:RuntimeSettingsValues):RuntimeFeatureSettings {
            fun b(key:String)=prefs.getBoolean(key)
            fun i(key:String)=prefs.getInt(key)
            return RuntimeFeatureSettings(
                master=b("master_on"),
                status=b("status_bar"),
                controls=b(SettingsKeys.LEGACY_CLEAR_SCREEN),
                longPress=b("video_longpress_settings"),
                player=b(SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR),
                ads=b("hide_all_ads"),
                vip=b("vip_unlock"),
                vipIcon=b("vip_icon"),
                mineShortcuts=b("hide_mine_shortcuts"),
                refresh=b("pull_refresh"),
                topZone=b("top_zone"),
                navBar=b(SettingsKeys.HIDE_SYSTEM_NAVIGATION),
                progress=b(SettingsKeys.LEGACY_HIDE_PROGRESS),
                restorePause=b("restore_controls_pause"),
                maxQuality=b(SettingsKeys.MAX_QUALITY),
                defaultSpeedOn=b("default_speed"),
                notification=b("notification_menu"),
                downloadUnlimited=b("download_limit_unlimit"),
                shoppingMall=com.yagay.xhongguo.SettingsConsolidation.mallDisabled(prefs.navigationEnabled()) { b(it) },
                speed=com.yagay.xhongguo.PlaybackSpeedPolicy.normalizeFor(prefs.getFloat("default_speed_value"),b(com.yagay.xhongguo.PlaybackSpeedPolicy.EXPERIMENTAL)),
                doubleTap=b(SettingsKeys.DISABLE_DOUBLE_TAP),oled=b("oled_protect"),
                dailyEpisode=i("download_limit_one_day_episode"),
                dailySeries=i("download_limit_one_day_series"),
                totalSeries=i("download_limit_total_series"),
                doubleTapReveal=b(com.yagay.xhongguo.VideoGesturePolicy.REVEAL),menuReveal=b(com.yagay.xhongguo.VideoGesturePolicy.MENU),
                lockSpeed=b(com.yagay.xhongguo.PlaybackSpeedPolicy.LOCK),
                portraitDoubleComment=b("double_tap_open_comment_portrait"),
                landscapeDoubleComment=b("double_tap_open_comment_landscape"),
                landscapeReverse=b("landscape_reverse_rotation"),
                portraitFill=i(com.yagay.xhongguo.VideoFillPolicy.PORTRAIT),
                landscapeFill=i(com.yagay.xhongguo.VideoFillPolicy.LANDSCAPE),
                hideMineBadge=b("player_control_home_red_dot"),
                portraitDoubleTapMode=prefs.doubleTapMode(com.yagay.xhongguo.VideoGesturePolicy.PORTRAIT),
                landscapeDoubleTapMode=prefs.doubleTapMode(com.yagay.xhongguo.VideoGesturePolicy.LANDSCAPE),
                downloadMaxQuality=b(SettingsKeys.DOWNLOAD_MAX_QUALITY))
        }
    }
}
