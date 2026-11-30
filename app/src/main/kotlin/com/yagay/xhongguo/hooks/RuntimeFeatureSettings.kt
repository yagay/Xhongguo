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
            fun b(key:String,default:Boolean=false)=prefs.getBoolean(key,default)
            fun i(key:String)=prefs.getInt(key,99999)
            return RuntimeFeatureSettings(
                master=b("master_on",false),
                status=b("status_bar",false),
                controls=b("control_hide",false),
                longPress=b("video_longpress_settings",true),
                player=b("player_bar",false),
                ads=b("hide_all_ads",true),
                vip=b("vip_unlock",false),
                vipIcon=b("vip_icon",false),
                mineShortcuts=b("hide_mine_shortcuts",true),
                refresh=b("pull_refresh",false),
                topZone=b("top_zone",false),
                navBar=b("nav_bar_off",false),
                progress=b("progress_off",false),
                restorePause=b("restore_controls_pause",false),
                maxQuality=b("max_quality",false),
                defaultSpeedOn=b("default_speed",false),
                notification=b("notification_menu",false),
                downloadUnlimited=b("download_limit_unlimit",false),
                shoppingMall=com.yagay.xhongguo.SettingsConsolidation.mallDisabled { b(it,com.yagay.xhongguo.ModuleSettingsStore.defaultBoolean(it)) },
                speed=PlayerSpeedController.normalize(prefs.getFloat("default_speed_value",1f)),
                doubleTap=b("double_tap_comment"),oled=b("oled_protect"),
                dailyEpisode=i("download_limit_one_day_episode"),
                dailySeries=i("download_limit_one_day_series"),
                totalSeries=i("download_limit_total_series"))
        }
    }
}
