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
    fun read(owner:Activity?,engine:Any):Snapshot? {
        val before=NativePlaybackSession.identity(engine) ?: return null
        val metadata=metadata(owner,engine)
        val timeline=timeline(engine)
        val controls=controls(owner,engine)
        val after=NativePlaybackSession.identity(engine) ?: return null
        if(!DisplayIdentityPolicy.same(before.engine,before.generation,before.videoId,before.owner,before.ownership,
            after.engine,after.generation,after.videoId,after.owner,after.ownership))return null
        if(timeline!=null && (timeline.generation!=before.generation || timeline.videoId!=before.videoId))return null
        return Snapshot(metadata,timeline,controls)
    }
    fun timeline(engine:Any)=PlaybackTimelineProvider.readForDisplay(engine)
    fun controls(owner:Activity?,engine:Any?)=EpisodeNavigator.controls(owner,engine)
    fun metadata(owner:Activity?,engine:Any)=MediaMetadataRepository.read(owner,engine,false,null,null,null)
}


/** Compare by reference for native engine and Activity; native equals() is not ownership. */
internal object DisplayIdentityPolicy {
    fun same(engine:Any,generation:Long,video:String?,owner:Any?,ownership:Any,
             nextEngine:Any,nextGeneration:Long,nextVideo:String?,nextOwner:Any?,nextOwnership:Any):Boolean =
        engine===nextEngine && generation==nextGeneration && video==nextVideo &&
            owner===nextOwner && ownership===nextOwnership
}
