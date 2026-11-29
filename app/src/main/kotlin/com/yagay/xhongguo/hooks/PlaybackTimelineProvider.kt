package com.yagay.xhongguo.hooks


/** Read-only sample of the confirmed engine, never a preloaded player. */
internal object PlaybackTimelineProvider {
    data class Sample(val generation: Long, val videoId: String?, val position: Long, val duration: Long, val playing: Boolean)
    private data class Cached(val engine:java.lang.ref.WeakReference<Any>,val at:Long,val sample:Sample)
    @Volatile private var cached:Cached?=null
    fun invalidate() { cached=null }
    /** Display consumers may share one very recent native sample.
     * Transport and verification callers keep the existing 48ms contract. */
    fun readForDisplay(engine:Any):Sample?=read(engine,160L)
    fun read(engine:Any):Sample?=read(engine,48L)
    private fun read(engine:Any,maxAge:Long):Sample? {
        if (NativePlaybackSession.engine() !== engine) return null
        val generation = NativePlaybackSession.generation()
        val id = NativePlaybackSession.videoId(engine)
        val onMain=android.os.Looper.myLooper()==android.os.Looper.getMainLooper()
        val now=android.os.SystemClock.uptimeMillis()
        if(onMain && id!=null && !PlaybackTransport.inProgress()) {
            cached?.takeIf { it.engine.get()===engine && it.sample.generation==generation &&
                it.sample.videoId==id && now-it.at in 0L..maxAge }?.let { return it.sample }
        }
        val duration=PlaybackSdkContract.duration(engine) ?: return null
        val position=PlaybackSdkContract.position(engine,duration) ?: return null
        if (generation != NativePlaybackSession.generation() || id != NativePlaybackSession.videoId(engine) ||
            NativePlaybackSession.engine() !== engine || duration !in 1000L..86_400_000L ||
            position !in 0L..(duration + 5000L)) return null
        val result=Sample(generation, id, position.coerceAtMost(duration), duration, NativePlaybackSession.playing(engine))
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
