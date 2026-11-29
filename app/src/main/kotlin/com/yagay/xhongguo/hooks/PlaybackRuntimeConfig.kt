package com.yagay.xhongguo.hooks

import android.content.Context
import android.content.SharedPreferences
import com.yagay.xhongguo.ModuleSettingsStore

/** One immutable configuration snapshot for the two V3 display modes. */
internal data class PlaybackRuntimeConfig(val master:Boolean,val mode:Mode,val systemMedia:Boolean,val miniRatio:Int=0,
    val protectUnknownPause:Boolean=true,val protectUnknownStop:Boolean=false,val miniFallback:Boolean=true) {
    enum class Mode { OFF,AUDIO,AUDIO_BAR,MINI }
    companion object {
        private var appliedMode:Mode?=null
        private var appliedMaster:Boolean?=null
        fun read(prefs:SharedPreferences):PlaybackRuntimeConfig {
            fun b(key:String)=prefs.getBoolean(key,ModuleSettingsStore.defaultBoolean(key))
            val mode=when {
                b("in_app_continuous_playback")->if(b("in_app_audio_bar")) Mode.AUDIO_BAR else Mode.AUDIO
                b("in_app_mini_player")->Mode.MINI
                else->Mode.OFF
            }
            return PlaybackRuntimeConfig(b("master_on"),mode,b("system_media_playback"),prefs.getInt("mini_window_ratio",0).coerceIn(0,2),
                b("continuity_protect_unknown_pause"),b("continuity_protect_unknown_stop"),b("mini_fallback_bar"))
        }
        fun apply(ctx:Context,c:PlaybackRuntimeConfig) {
            PlaybackCoordinator.configureStopPolicy(c.master && c.mode!=Mode.OFF && c.protectUnknownPause,
                c.master && c.mode!=Mode.OFF && c.protectUnknownStop)
            InAppMiniPlayer.displayEnabled=c.master && c.mode==Mode.MINI
            InAppMiniPlayer.configureRatio(c.miniRatio)
            InAppAudioBar.configure(c.master && c.mode==Mode.AUDIO_BAR,c.miniFallback)
            InAppPlaybackContinuity.configure(ctx,c.master && c.mode!=Mode.OFF)
            // Activity resume is not a configuration change; avoid repeatedly
            // hiding/restoring an existing presentation for the same settings.
            if(appliedMode!=c.mode || appliedMaster!=c.master) {
                appliedMode=c.mode;appliedMaster=c.master
                InAppPlaybackContinuity.onDisplayModeChanged()
            }
            SystemMediaBridge.configure(ctx,c.master && c.systemMedia)
        }
    }
}
