package com.yagay.xhongguo.hooks

import android.content.Context
import android.content.SharedPreferences
import com.yagay.xhongguo.ModuleSettingsStore

/** One immutable configuration snapshot for the two V3 display modes. */
internal data class PlaybackRuntimeConfig(val master:Boolean,val mode:Mode,val systemMedia:Boolean,val miniRatio:Int=0,
    val protectUnknownPause:Boolean=true,val protectUnknownStop:Boolean=false,val miniFallback:Boolean=true) {
    enum class Mode { OFF,AUDIO,AUDIO_BAR,MINI }
    companion object {
        private var applied:PlaybackRuntimeConfig?=null
        fun read(prefs:SharedPreferences):PlaybackRuntimeConfig {
            fun b(key:String)=prefs.getBoolean(key,ModuleSettingsStore.defaultBoolean(key))
            val mode=Mode.entries[com.yagay.xhongguo.AppPlaybackModePolicy.read(
                b("in_app_continuous_playback"),b("in_app_audio_bar"),b("in_app_mini_player"))]
            return PlaybackRuntimeConfig(b("master_on"),mode,b("system_media_playback"),prefs.getInt("mini_window_ratio",0).coerceIn(0,2),
                b("continuity_protect_unknown_pause"),b("continuity_protect_unknown_stop"),b("mini_fallback_bar"))
        }
        fun apply(ctx:Context,c:PlaybackRuntimeConfig,force:Boolean=false) {
            val old=applied
            val all=force || old==null
            val modeChanged=all || old?.mode!=c.mode || old?.master!=c.master
            if(modeChanged || old?.protectUnknownPause!=c.protectUnknownPause ||
                old?.protectUnknownStop!=c.protectUnknownStop)
                PlaybackCoordinator.configureStopPolicy(c.master && c.mode!=Mode.OFF && c.protectUnknownPause,
                    c.master && c.mode!=Mode.OFF && c.protectUnknownStop)
            if(modeChanged)InAppMiniPlayer.displayEnabled=c.master && c.mode==Mode.MINI
            if(all || old?.miniRatio!=c.miniRatio)InAppMiniPlayer.configureRatio(c.miniRatio)
            if(modeChanged || old?.miniFallback!=c.miniFallback)InAppAudioBar.configure(c.master && c.mode==Mode.AUDIO_BAR,c.miniFallback)
            if(all || (old?.let { it.master && it.mode!=Mode.OFF })!=(c.master && c.mode!=Mode.OFF))
                InAppPlaybackContinuity.configure(ctx,c.master && c.mode!=Mode.OFF)
            if(modeChanged)InAppPlaybackContinuity.onDisplayModeChanged()
            if(all || (old?.let { it.master && it.systemMedia })!=(c.master && c.systemMedia))
                SystemMediaBridge.configure(ctx,c.master && c.systemMedia)
            applied=c
        }
    }
}
