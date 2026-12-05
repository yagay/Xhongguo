package com.yagay.xhongguo.hooks

import android.app.Activity

/** Demand-driven display data. Cache only the already verified native metadata
 * path, and validate it again before reuse. No fallback heuristic is promoted. */
internal object PlaybackDisplaySnapshot {
    data class Snapshot(val metadata:MediaMetadataRepository.Snapshot,
        val timeline:PlaybackTimelineProvider.Sample?,val controls:EpisodeNavigator.Controls,
        val identity:NativePlaybackSession.Identity,val playing:Boolean)
    // Each source owns its validated cache. An aggregate cache after all
    // three reads only duplicates identity state and cannot save reflection.
    fun invalidate() { PlaybackTimelineProvider.invalidate() }
    fun read(owner:Activity?,engine:Any):Snapshot? {
        val before=NativePlaybackSession.identity(engine) ?: return null
        val metadata=metadata(before,owner) ?: return null
        val timeline=timeline(before)
        val controls=readConfirmed(before) { controls(owner,engine) } ?: return null
        val playing=playing(before,timeline) ?: return null
        if(!valid(before))return null
        return Snapshot(metadata,timeline,controls,before,playing)
    }
    fun valid(before:NativePlaybackSession.Identity):Boolean {
        val after=NativePlaybackSession.identity(before.engine) ?: return false
        return DisplayIdentityPolicy.same(before.engine,before.generation,before.videoId,before.owner,before.ownership,
            after.engine,after.generation,after.videoId,after.owner,after.ownership)
    }
    fun <T:Any> readConfirmed(before:NativePlaybackSession.Identity,read:()->T):T? {
        val result=read()
        return result.takeIf { valid(before) }
    }
    /** Prefer the shared timeline sample; unknown duration must not disable
     * the play/pause button. Native state remains the fallback. */
    fun playing(before:NativePlaybackSession.Identity,sample:PlaybackTimelineProvider.Sample?=null):Boolean? =
        readConfirmed(before) {
            if(sample!=null && sample.generation==before.generation && sample.videoId==before.videoId)sample.playing
            else NativePlaybackSession.playing(before.engine)
        }
    fun timeline(engine:Any)=PlaybackTimelineProvider.readForDisplay(engine)
    fun controls(owner:Activity?,engine:Any?)=EpisodeNavigator.controls(owner,engine)
    fun metadata(owner:Activity?,engine:Any)=MediaMetadataRepository.read(owner,engine,false)
    fun metadata(before:NativePlaybackSession.Identity,owner:Activity?=before.owner,includeUi:Boolean=false)=
        readConfirmed(before) { MediaMetadataRepository.read(owner,before.engine,includeUi) }
            ?.takeIf { it.engineVideoId==before.videoId }
    fun timeline(before:NativePlaybackSession.Identity)=timeline(before.engine)?.takeIf {
        it.generation==before.generation && it.videoId==before.videoId && valid(before)
    }
    fun controls(before:NativePlaybackSession.Identity)=
        readConfirmed(before) { controls(before.owner,before.engine) }
}


/** Compare by reference for native engine and Activity; native equals() is not ownership. */
internal object DisplayIdentityPolicy {
    fun same(engine:Any,generation:Long,video:String?,owner:Any?,ownership:Any,
             nextEngine:Any,nextGeneration:Long,nextVideo:String?,nextOwner:Any?,nextOwnership:Any):Boolean =
        engine===nextEngine && generation==nextGeneration && video==nextVideo &&
            owner===nextOwner && ownership===nextOwnership
}
