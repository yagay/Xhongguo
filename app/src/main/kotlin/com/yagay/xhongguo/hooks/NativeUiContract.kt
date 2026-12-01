package com.yagay.xhongguo.hooks

import android.view.View

/** APK-confirmed VideoShop seek bar hierarchy. No guessed resource IDs. */
internal object NativeUiContract {
    private val seekBars = setOf(
        "com.ss.android.videoshop.commonbase.widget.SeekBarForNewUI",
        "com.ss.android.videoshop.layer.widget.SSSeekBar",
        "com.ss.android.videoshop.layer.progressbar.SSProgressBar",
        "com.dragon.read.component.seriessdk.ui.progressbarlayer.SSSeekBarFixed",
        "com.dragon.read.component.seriessdk.ui.progressbarlayer.SeriesProhibitVerticalScrollSeekBar"
    )
    private val cache=object:LinkedHashMap<Class<*>,Boolean>(32,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Boolean>)=size>96
    }
    @Synchronized private fun matches(type:Class<*>):Boolean=cache.getOrPut(type) {
        seekBars.any { NativeMetadataAccess.extendsType(type,it) }
    }
    fun isVideoSeekBar(view: View): Boolean = matches(view.javaClass) || NativeTimelineContract.supports(view)
}
