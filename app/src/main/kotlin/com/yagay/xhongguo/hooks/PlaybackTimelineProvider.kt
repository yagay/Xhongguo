package com.yagay.xhongguo.hooks


/** Read-only sample of the confirmed engine, never a preloaded player. */
internal object PlaybackTimelineProvider {
    data class Sample(val generation: Long, val videoId: String?, val position: Long, val duration: Long, val playing: Boolean)
    private data class Cached(val engine:java.lang.ref.WeakReference<Any>,val at:Long,val sample:Sample,
                              val owner:java.lang.ref.WeakReference<android.app.Activity>,val hadOwner:Boolean,
                              val ownership:NativePlaybackSession.Ownership,val revision:Any,
                              val media:MediaSample?=null) {
        fun matches(identity:NativePlaybackSession.Identity):Boolean {
            val page=owner.get()
            return (!hadOwner || page!=null) && page===identity.owner && ownership==identity.ownership
        }
    }
    @Volatile private var cached:Cached?=null
    fun invalidate() { cached=null }
    /** Display consumers may share one very recent native sample.
     * Transport and verification callers keep the existing 48ms contract. */
    fun readForDisplay(engine:Any):Sample?=read(engine,160L)
    fun read(engine:Any):Sample?=read(engine,48L)
    data class MediaSample(val timeline:Sample,val loadedPercent:Int?,val speed:Float?)
    fun readMedia(engine:Any,fresh:Boolean):MediaSample? {
        val before=NativePlaybackSession.identity(engine) ?: return null
        val revision=NativePlaybackSession.eventRevision(engine) ?: return null
        val sample=if(fresh)read(engine,-1L) else readForDisplay(engine)
        if(sample==null)return null
        val now=android.os.SystemClock.uptimeMillis()
        val onMain=android.os.Looper.myLooper()==android.os.Looper.getMainLooper()
        val record=cached
        if(!fresh && onMain && !PlaybackTransport.inProgress())record?.takeIf {
            it.engine.get()===engine && it.sample===sample && it.revision===revision &&
                now-it.at in 0L..160L && PlaybackDisplaySnapshot.valid(before)
        }?.media?.let { return it }
        val loaded=PlaybackSdkContract.loadedPercent(engine)
        val speed=PlaybackSdkContract.speed(engine)
        val identity=NativePlaybackSession.identity(engine) ?: return null
        if(identity.generation!=sample.generation || identity.videoId!=sample.videoId ||
            !PlaybackDisplaySnapshot.valid(before) || NativePlaybackSession.eventRevision(engine)!==revision)return null
        val result=MediaSample(sample,loaded,speed)
        if(onMain && !PlaybackTransport.inProgress() && record!=null && cached===record && record.sample===sample &&
            record.revision===revision)cached=record.copy(media=result)
        return result
    }
    /** Compatibility data is never mixed with a confirmed engine's sample.
     * The consumer must still hold its own exact engine when publishing. */
    data class Projection(val duration:Long?,val position:Long?,val loadedPercent:Int?,val speed:Float?,
                          val videoId:String?,val generation:Long?,val identity:NativePlaybackSession.Identity?=null)
    fun projectionCurrent(engine:Any,sample:Projection):Boolean {
        val id=sample.identity ?: return false
        return id.engine===engine && PlaybackDisplaySnapshot.valid(id)
    }
    fun readProjection(engine:Any,fresh:Boolean):Projection? {
        if(ContractResolver.legacyValue(engine,"isReleased")==true)return null
        val before=NativePlaybackSession.identity(engine)
        if(before!=null) {
            val sample=readMedia(engine,fresh) ?: return null
            val timeline=sample.timeline
            if(timeline.generation!=before.generation || timeline.videoId!=before.videoId)return null
            return Projection(timeline.duration,timeline.position,sample.loadedPercent,sample.speed,
                timeline.videoId,timeline.generation,before).takeIf { projectionCurrent(engine,it) }
        }
        return null
    }
    private fun read(engine:Any,maxAge:Long):Sample? {
        val identity=NativePlaybackSession.identity(engine) ?: return null
        val revision=NativePlaybackSession.eventRevision(engine) ?: return null
        val generation=identity.generation
        val id=identity.videoId
        val onMain=android.os.Looper.myLooper()==android.os.Looper.getMainLooper()
        val now=android.os.SystemClock.uptimeMillis()
        if(maxAge>=0L && onMain && id!=null && !PlaybackTransport.inProgress()) {
            cached?.takeIf { it.engine.get()===engine && it.revision===revision && it.sample.generation==generation &&
                it.sample.videoId==id && now-it.at in 0L..maxAge && it.matches(identity) && PlaybackDisplaySnapshot.valid(identity) }?.let { return it.sample }
        }
        val duration=PlaybackSdkContract.duration(engine) ?: return null
        val position=PlaybackSdkContract.position(engine,duration) ?: return null
        val playing=NativePlaybackSession.playing(engine)
        val verified=NativePlaybackSession.identity(engine) ?: return null
        if (generation!=verified.generation || id!=verified.videoId || !PlaybackDisplaySnapshot.valid(identity) ||
            NativePlaybackSession.eventRevision(engine)!==revision || duration !in 1000L..86_400_000L ||
            position !in 0L..(duration + 5000L)) return null
        val result=Sample(generation, id, position.coerceAtMost(duration), duration, playing)
        if(onMain && id!=null && !PlaybackTransport.inProgress())cached=Cached(java.lang.ref.WeakReference(engine),now,result,
            java.lang.ref.WeakReference(identity.owner),identity.owner!=null,identity.ownership,revision)
        return result
    }
    fun format(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000
        fun two(v:Long)=if(v<10L)"0"+v else v.toString()
        return if(s>=3600L) (s/3600).toString()+":"+two(s/60%60)+":"+two(s%60)
            else two(s/60)+":"+two(s%60)
    }
    fun formatRange(sample:Sample)=format(sample.position)+" / "+format(sample.duration)
    fun target(duration: Long, fraction: Float): Long =
        (duration.coerceAtLeast(0L) * fraction.coerceIn(0f, 1f).toDouble()).toLong()
}
