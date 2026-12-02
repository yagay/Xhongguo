package com.yagay.xhongguo.hooks

import android.app.Activity

internal object PageEnvironment {
    fun alive(owner:Activity?)=owner!=null && !owner.isDestroyed && !owner.isFinishing
    fun focused(owner:Activity?)=alive(owner) && owner?.hasWindowFocus()==true
    fun foreground(owner:Activity?)=focused(owner) && !PlaybackCoordinator.isAppBackground()
    data class Snapshot(val owner:Activity?,val engine:Any?,val focused:Boolean,val background:Boolean) {
        val page by lazy { NativeBusinessResolver.page(owner,engine) }
        val foreground get()=focused && !background
        fun current()=owner!=null && alive(owner) && NativePlaybackSession.currentFor(owner)===engine
    }
    fun capture(owner:Activity?):Snapshot=Snapshot(owner,NativePlaybackSession.currentFor(owner),focused(owner),PlaybackCoordinator.isAppBackground())
}
