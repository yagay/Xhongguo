package com.yagay.xhongguo.hooks

import android.content.Context
import android.content.SharedPreferences
import com.yagay.xhongguo.ModuleSettingsStore

/** One immutable configuration snapshot for the two V3 display modes. */
internal data class PlaybackRuntimeConfig(val master:Boolean,val mode:Mode,val systemMedia:Boolean,val miniRatio:Int=0) {
    enum class Mode { OFF,AUDIO,MINI }
    companion object {
        fun read(prefs:SharedPreferences):PlaybackRuntimeConfig {
            fun b(key:String)=prefs.getBoolean(key,ModuleSettingsStore.defaultBoolean(key))
            val mode=when {
                b("in_app_continuous_playback")->Mode.AUDIO
                b("in_app_mini_player")->Mode.MINI
                else->Mode.OFF
            }
            return PlaybackRuntimeConfig(b("master_on"),mode,b("system_media_playback"),prefs.getInt("mini_window_ratio",0).coerceIn(0,2))
        }
        fun apply(ctx:Context,c:PlaybackRuntimeConfig) {
            InAppMiniPlayer.displayEnabled=c.master && c.mode==Mode.MINI
            InAppMiniPlayer.configureRatio(c.miniRatio)
            InAppPlaybackContinuity.configure(ctx,c.master && c.mode!=Mode.OFF)
            InAppPlaybackContinuity.onDisplayModeChanged()
            SystemMediaBridge.configure(ctx,c.master && c.systemMedia)
        }
    }
}
