package com.yagay.xhongguo.hooks
import android.app.Activity

/** One immutable event envelope from the committed native-session callback.
 * Exact native action is retained for compatibility adapters. */
internal data class PlaybackEvent(val engine:Any,val action:String,val owner:Activity?,
    val generation:Long,val identity:NativePlaybackSession.Identity?,val revision:Any?) {
    val kind=PlaybackEventKind.from(action)
    fun current():Boolean=identity?.let(PlaybackDisplaySnapshot::valid)==true &&
        revision!=null && NativePlaybackSession.eventRevision(engine)===revision
    fun terminalCurrent():Boolean {
        val live=NativePlaybackSession.eventRevision(engine)
        // Retire a different engine, but never tear down a newer record on the same one.
        return live==null || live===revision
    }
    companion object {
        fun capture(engine:Any,action:String,owner:Activity?)=PlaybackEvent(engine,action,owner,
            NativePlaybackSession.generation(),NativePlaybackSession.identity(engine),NativePlaybackSession.eventRevision(engine))
    }
}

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
