package com.yagay.xhongguo.hooks

import android.app.Activity

/** Demand-driven display data. Cache only the already verified native metadata
 * path, and validate it again before reuse. No fallback heuristic is promoted. */
internal object PlaybackDisplaySnapshot {
    data class Snapshot(val metadata:MediaMetadataRepository.Snapshot,
        val timeline:PlaybackTimelineProvider.Sample?,val controls:EpisodeNavigator.Controls)
    // Each source owns its validated cache. An aggregate cache after all
    // three reads only duplicates identity state and cannot save reflection.
    fun invalidate() { PlaybackTimelineProvider.invalidate() }
    fun read(owner:Activity?,engine:Any):Snapshot {
        val metadata=metadata(owner,engine)
        val timeline=timeline(engine)
        val controls=controls(owner,engine)
        return Snapshot(metadata,timeline,controls)
    }
    fun timeline(engine:Any)=PlaybackTimelineProvider.readForDisplay(engine)
    fun controls(owner:Activity?,engine:Any?)=EpisodeNavigator.controls(owner,engine)
    fun metadata(owner:Activity?,engine:Any)=MediaMetadataRepository.read(owner,engine,false,null,null,null)
}
