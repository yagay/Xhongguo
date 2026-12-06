package com.yagay.hook

import android.media.session.PlaybackState

/** Native-independent Android media publication. No transport side effects. */
object CommonMediaPlaybackState {
    @JvmStatic fun actions(canSeek:Boolean,previous:Boolean,next:Boolean):Long {
        var actions=PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if(canSeek)actions=actions or PlaybackState.ACTION_SEEK_TO
        if(previous)actions=actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if(next)actions=actions or PlaybackState.ACTION_SKIP_TO_NEXT
        return actions
    }
    @JvmStatic fun build(playing:Boolean,canSeek:Boolean,position:Long,buffered:Long,speed:Float,
                         previous:Boolean,next:Boolean,elapsed:Long):PlaybackState {
        val builder=PlaybackState.Builder().setActions(actions(canSeek,previous,next))
            .setState(if(playing)PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                if(position>=0L)position else PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                if(playing)speed else 0f,elapsed)
        if(buffered>=0L)builder.setBufferedPosition(buffered)
        return builder.build()
    }
}
