package com.yagay.xhongguo.hooks

import android.app.Activity

/** Demand-driven display facade. Never used to authorize transport or infer
 * native ownership. Existing providers retain their identity checks. */
internal object PlaybackDisplaySnapshot {
    data class Snapshot(val metadata:MediaMetadataRepository.Snapshot,
        val timeline:PlaybackTimelineProvider.Sample?,val controls:EpisodeNavigator.Controls)
    fun read(owner:Activity?,engine:Any):Snapshot=Snapshot(
        MediaMetadataRepository.read(owner,engine,false,null,null,null),
        PlaybackTimelineProvider.readForDisplay(engine),
        EpisodeNavigator.controls(owner,engine)
    )
    fun timeline(engine:Any)=PlaybackTimelineProvider.readForDisplay(engine)
    fun controls(owner:Activity?,engine:Any?)=EpisodeNavigator.controls(owner,engine)
    fun metadata(owner:Activity?,engine:Any)=MediaMetadataRepository.read(owner,engine,false,null,null,null)
}
