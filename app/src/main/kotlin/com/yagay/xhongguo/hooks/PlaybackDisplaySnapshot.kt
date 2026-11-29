package com.yagay.xhongguo.hooks

import android.app.Activity

/** Demand-driven display data. Cache only the already verified native metadata
 * path, and validate it again before reuse. No fallback heuristic is promoted. */
internal object PlaybackDisplaySnapshot {
    data class Snapshot(val metadata:MediaMetadataRepository.Snapshot,
        val timeline:PlaybackTimelineProvider.Sample?,val controls:EpisodeNavigator.Controls)
    private data class Cached(val engine:java.lang.ref.WeakReference<Any>,val owner:java.lang.ref.WeakReference<Activity>,
        val generation:Long,val revision:Long,val at:Long,val snapshot:Snapshot)
    private var cached:Cached?=null
    fun invalidate() { cached=null }
    fun read(owner:Activity?,engine:Any):Snapshot {
        val native=MediaMetadataRepository.sharedNative(owner,engine)
        val now=android.os.SystemClock.uptimeMillis()
        val main=android.os.Looper.myLooper()==android.os.Looper.getMainLooper()
        // Controls retain independent interruption checks, timeline retains
        // its identity check. Never use cached transport authorization.
        val metadata=native ?: MediaMetadataRepository.read(owner,engine,false,null,null,null)
        val timeline=PlaybackTimelineProvider.readForDisplay(engine)
        val controls=EpisodeNavigator.controls(owner,engine)
        if(main && native!=null && owner!=null && timeline!=null) {
            val generation=NativePlaybackSession.generation();val revision=MediaMetadataRepository.revision()
            cached?.takeIf { it.engine.get()===engine && it.owner.get()===owner && it.generation==generation &&
                it.revision==revision && now-it.at in 0L..125L && it.snapshot.metadata===metadata &&
                it.snapshot.timeline===timeline && it.snapshot.controls==controls }?.let { return it.snapshot }
            return Snapshot(metadata,timeline,controls).also {
                cached=Cached(java.lang.ref.WeakReference(engine),java.lang.ref.WeakReference(owner),generation,revision,now,it)
            }
        }
        return Snapshot(metadata,timeline,controls)
    }
    fun timeline(engine:Any)=PlaybackTimelineProvider.readForDisplay(engine)
    fun controls(owner:Activity?,engine:Any?)=EpisodeNavigator.controls(owner,engine)
    fun metadata(owner:Activity?,engine:Any)=MediaMetadataRepository.read(owner,engine,false,null,null,null)
}
