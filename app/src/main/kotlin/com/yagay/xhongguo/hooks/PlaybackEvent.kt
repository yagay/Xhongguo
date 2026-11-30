package com.yagay.xhongguo.hooks
import android.app.Activity

/** One immutable event envelope from the committed native-session callback.
 * Exact native action is retained for compatibility adapters. */
internal data class PlaybackEvent(val engine:Any,val action:String,val owner:Activity?,
    val generation:Long,val identity:NativePlaybackSession.Identity?) {
    val kind=PlaybackEventKind.from(action)
    companion object {
        fun capture(engine:Any,action:String,owner:Activity?)=PlaybackEvent(engine,action,owner,
            NativePlaybackSession.generation(),NativePlaybackSession.identity(engine))
    }
}
