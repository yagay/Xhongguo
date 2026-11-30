package com.yagay.xhongguo.hooks


/** Read-only sample of the confirmed engine, never a preloaded player. */
internal object PlaybackTimelineProvider {
    data class Sample(val generation: Long, val videoId: String?, val position: Long, val duration: Long, val playing: Boolean)
    private data class Cached(val engine:java.lang.ref.WeakReference<Any>,val at:Long,val sample:Sample)
    @Volatile private var cached:Cached?=null
    private data class CachedMedia(val engine:java.lang.ref.WeakReference<Any>,val at:Long,val sample:MediaSample)
    @Volatile private var cachedMedia:CachedMedia?=null
    fun invalidate() { cached=null;cachedMedia=null }
    /** Display consumers may share one very recent native sample.
     * Transport and verification callers keep the existing 48ms contract. */
    fun readForDisplay(engine:Any):Sample?=read(engine,160L)
    fun read(engine:Any):Sample?=read(engine,48L)
    data class MediaSample(val timeline:Sample,val loadedPercent:Int?,val speed:Float?)
    fun readMedia(engine:Any,fresh:Boolean):MediaSample? {
        val sample=if(fresh)read(engine) else readForDisplay(engine)
        if(sample==null)return null
        val now=android.os.SystemClock.uptimeMillis()
        val onMain=android.os.Looper.myLooper()==android.os.Looper.getMainLooper()
        if(!fresh && onMain && !PlaybackTransport.inProgress())cachedMedia?.takeIf {
            it.engine.get()===engine && it.sample.timeline===sample && now-it.at in 0L..160L
        }?.let { return it.sample }
        val loaded=PlaybackSdkContract.loadedPercent(engine)
        val speed=PlaybackSdkContract.speed(engine)
        val identity=NativePlaybackSession.identity(engine) ?: return null
        if(identity.generation!=sample.generation || identity.videoId!=sample.videoId)return null
        val result=MediaSample(sample,loaded,speed)
        if(onMain && !PlaybackTransport.inProgress())cachedMedia=CachedMedia(java.lang.ref.WeakReference(engine),now,result)
        return result
    }
    private fun read(engine:Any,maxAge:Long):Sample? {
        val identity=NativePlaybackSession.identity(engine) ?: return null
        val generation=identity.generation
        val id=identity.videoId
        val onMain=android.os.Looper.myLooper()==android.os.Looper.getMainLooper()
        val now=android.os.SystemClock.uptimeMillis()
        if(onMain && id!=null && !PlaybackTransport.inProgress()) {
            cached?.takeIf { it.engine.get()===engine && it.sample.generation==generation &&
                it.sample.videoId==id && now-it.at in 0L..maxAge }?.let { return it.sample }
        }
        val duration=PlaybackSdkContract.duration(engine) ?: return null
        val position=PlaybackSdkContract.position(engine,duration) ?: return null
        val playing=NativePlaybackSession.playing(engine)
        val verified=NativePlaybackSession.identity(engine) ?: return null
        if (generation!=verified.generation || id!=verified.videoId || duration !in 1000L..86_400_000L ||
            position !in 0L..(duration + 5000L)) return null
        val result=Sample(generation, id, position.coerceAtMost(duration), duration, playing)
        if(onMain && id!=null && !PlaybackTransport.inProgress())cached=Cached(java.lang.ref.WeakReference(engine),now,result)
        return result
    }
    fun format(ms: Long): String {
        val s = ms.coerceAtLeast(0L) / 1000
        fun two(v:Long)=if(v<10L)"0"+v else v.toString()
        return if(s>=3600L) (s/3600).toString()+":"+two(s/60%60)+":"+two(s%60)
            else two(s/60)+":"+two(s%60)
    }
    fun target(duration: Long, fraction: Float): Long =
        (duration.coerceAtLeast(0L) * fraction.coerceIn(0f, 1f).toDouble()).toLong()
}
