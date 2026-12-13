package com.yagay.xhongguo.hooks

import android.app.Activity
import android.widget.TextView

/** Native bind owns episode publication; playback events never drive it. */
internal object SeriesEpisodeLabel {
    @Volatile private var enabled=false
    fun active()=enabled
    fun configure(prefs:RuntimeSettingsValues) {
        val next=prefs.getBoolean("master_on",false)&&prefs.getBoolean("series_current_episode_label",false)
        if(next==enabled)return
        enabled=next
        NativeCatalogEpisode.refresh()
        NativeTextCatalogEpisode.refresh()
    }
    // Existing lifecycle entry points no longer drive renderer scans.
    fun resume(a:Activity) { if(enabled) { NativeCatalogEpisode.refresh();NativeTextCatalogEpisode.refresh() } }
    fun leave(a:Activity?)=Unit
    fun onPlaybackEvent(a:Activity?)=Unit
    fun scan(a:Activity?)=Unit
    fun nativeText(v:TextView):String=PlaybackTextCleanup.original(v).toString()
}
