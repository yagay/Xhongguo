package com.yagay.xhongguo.hooks

/** Typed classification; retain raw SDK action for native adapters. */
internal enum class PlaybackEventKind {
    PLAY,PAUSE,STOP,RELEASE,OTHER;
    val terminal:Boolean get()=this==STOP || this==RELEASE
    companion object {
        fun from(action:String)=when {
            action=="play" || action=="start"->PLAY
            action=="pause"->PAUSE
            action=="stop"->STOP
            action.startsWith("release")->RELEASE
            else->OTHER
        }
    }
}
