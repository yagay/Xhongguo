package com.yagay.xhongguo.hooks

import android.app.Activity
import android.widget.TextView
import java.lang.ref.WeakReference

/** The catalogue renderer owns the display label. Keep only lifecycle and
 * configuration here; never select a TextView from its wording or bounds. */
internal object SeriesEpisodeLabel {
    @Volatile private var enabled=false
    private var owner=WeakReference<Activity>(null)
    fun active()=enabled
    fun configure(prefs:RuntimeSettingsValues) {
        val next=prefs.getBoolean("master_on",false)&&prefs.getBoolean("series_current_episode_label",false)
        if(next==enabled)return
        enabled=next
        NativeComposeCatalog.refresh()
    }
    fun resume(a:Activity) { owner=WeakReference(a);if(enabled)NativeComposeCatalog.refresh() }
    fun leave(a:Activity?) { if(owner.get()===a)owner.clear() }
    fun onPlaybackEvent(a:Activity?) { if(enabled && a!=null && owner.get()===a)NativeComposeCatalog.refresh() }
    fun scan(a:Activity?) { if(enabled && a!=null && owner.get()===a)NativeComposeCatalog.refresh() }
    fun nativeText(v:TextView):String=PlaybackTextCleanup.original(v).toString()
}
