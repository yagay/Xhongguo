package com.yagay.xhongguo.hooks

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
    val totalSeries:Int
) {
    companion object {
        fun read(values:Map<String,*>):RuntimeFeatureSettings = read(RuntimeSettingsValues(values))
        fun read(prefs:RuntimeSettingsValues):RuntimeFeatureSettings {
            fun b(key:String)=prefs.getBoolean(key)
            fun i(key:String)=prefs.getInt(key)
            return RuntimeFeatureSettings(
                master=b("master_on"),
                status=b("status_bar"),
                controls=b("control_hide"),
                longPress=b("video_longpress_settings"),
                player=b("player_bar"),
                ads=b("hide_all_ads"),
                vip=b("vip_unlock"),
                vipIcon=b("vip_icon"),
                mineShortcuts=b("hide_mine_shortcuts"),
                refresh=b("pull_refresh"),
                topZone=b("top_zone"),
                navBar=b("nav_bar_off"),
                progress=b("progress_off"),
                restorePause=b("restore_controls_pause"),
                maxQuality=b("max_quality"),
                defaultSpeedOn=b("default_speed"),
                notification=b("notification_menu"),
                downloadUnlimited=b("download_limit_unlimit"),
                shoppingMall=com.yagay.xhongguo.SettingsConsolidation.mallDisabled { b(it) },
                speed=PlayerSpeedController.normalize(prefs.getFloat("default_speed_value")),
                doubleTap=b("double_tap_comment"),oled=b("oled_protect"),
                dailyEpisode=i("download_limit_one_day_episode"),
                dailySeries=i("download_limit_one_day_series"),
                totalSeries=i("download_limit_total_series"))
        }
    }
}
