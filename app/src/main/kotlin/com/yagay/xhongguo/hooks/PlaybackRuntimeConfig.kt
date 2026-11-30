package com.yagay.xhongguo.hooks

import android.content.Context

/** One immutable configuration snapshot for the two V3 display modes. */
internal data class PlaybackRuntimeConfig(val master:Boolean,val mode:Mode,val systemMedia:Boolean,val miniRatio:Int=0,
    val protectUnknownPause:Boolean=true,val protectUnknownStop:Boolean=false,val miniFallback:Boolean=true) {
    enum class Mode { OFF,AUDIO,AUDIO_BAR,MINI }
    val continuity get()=master && mode!=Mode.OFF
    val videoMini get()=master && mode==Mode.MINI
    val audioBar get()=master && mode==Mode.AUDIO_BAR
    val background get()=master && systemMedia
    enum class Port { STOP_POLICY, RATIO, AUDIO_BAR, CONTINUITY, PAGE_DISPLAY, MANAGER_DISPLAY, MEDIA }
    companion object {
        @Volatile private var desired=PlaybackRuntimeConfig(false,Mode.OFF,false)
        private var requested:PlaybackRuntimeConfig?=null
        private val execution=SettingsExecutionCore(Port.entries.toList(),mapOf(
            Port.PAGE_DISPLAY to setOf(Port.CONTINUITY),
            Port.MANAGER_DISPLAY to setOf(Port.CONTINUITY)
        ))
        fun changes(old:PlaybackRuntimeConfig?,next:PlaybackRuntimeConfig,force:Boolean=false):Set<Port> {
            if(force || old==null)return Port.entries.toSet()
            val mode=old.mode!=next.mode || old.master!=next.master
            return buildSet {
                if(mode || old.protectUnknownPause!=next.protectUnknownPause || old.protectUnknownStop!=next.protectUnknownStop)add(Port.STOP_POLICY)
                if(old.miniRatio!=next.miniRatio)add(Port.RATIO)
                if(mode || old.miniFallback!=next.miniFallback)add(Port.AUDIO_BAR)
                if(old.continuity!=next.continuity)add(Port.CONTINUITY)
                if(mode) { add(Port.PAGE_DISPLAY);add(Port.MANAGER_DISPLAY) }
                if(old.background!=next.background)add(Port.MEDIA)
            }
        }
        fun current()=desired
        fun read(prefs:RuntimeSettingsValues):PlaybackRuntimeConfig {
            fun b(key:String)=prefs.getBoolean(key)
            val mode=Mode.entries[com.yagay.xhongguo.AppPlaybackModePolicy.read(
                b("in_app_continuous_playback"),b("in_app_audio_bar"),b("in_app_mini_player"))]
            return PlaybackRuntimeConfig(b("master_on"),mode,b("system_media_playback"),prefs.normalizedInt("mini_window_ratio"),
                b("continuity_protect_unknown_pause"),b("continuity_protect_unknown_stop"),b("mini_fallback_bar"))
        }
        fun apply(ctx:Context,c:PlaybackRuntimeConfig,force:Boolean=false) {
            val ports=changes(requested,c,force)
            // One immutable publication. Every pending consumer receives the
            // newest snapshot, even after another port failed.
            desired=c
            requested=c
            execution.apply(ports,{ port->
                when(port) {
                    Port.STOP_POLICY->PlaybackCoordinator.configureStopPolicy(c.continuity && c.protectUnknownPause,c.continuity && c.protectUnknownStop)
                    Port.RATIO->InAppMiniPlayer.configureRatio(c.miniRatio)
                    Port.AUDIO_BAR->InAppAudioBar.configure(c.audioBar,c.miniFallback)
                    Port.CONTINUITY->InAppPlaybackContinuity.configure(ctx,c.continuity)
                    Port.PAGE_DISPLAY->InAppPlaybackContinuity.onDisplayModeChanged()
                    Port.MANAGER_DISPLAY->NativeSeriesMiniBridge.onModeChanged()
                    Port.MEDIA->SystemMediaBridge.configure(ctx,c.background)
                }
            },{ port,error->
                com.yagay.xhongguo.FeatureTrace.route("playback-config:"+port.name,
                    com.yagay.xhongguo.FeatureTrace.Stage.ERROR,error.javaClass.simpleName)
            })
            // RuntimeSettingsEngine retains the parent subscriber if any
            // child is pending; unrelated child routes do not get repeated.
            check(!execution.hasPending()) { "playback configuration pending" }
        }
    }
}
