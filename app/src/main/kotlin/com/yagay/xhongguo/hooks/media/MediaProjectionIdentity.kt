package com.yagay.xhongguo.hooks

/** Projection changes on decoder replacement, known VID change, or a new
 * confirmed generation. Unknown legacy VID must not erase known metadata. */
internal object MediaProjectionIdentity {
    fun changed(replaced:Boolean,previousVideo:String?,nextVideo:String?,previousGeneration:Long,nextGeneration:Long):Boolean =
        replaced || (previousVideo!=null && nextVideo!=null && previousVideo!=nextVideo) ||
            (previousGeneration>=0 && nextGeneration>=0 && previousGeneration!=nextGeneration)
}


/** Local system-media projection, not a playback authority. Publish the
 * weak engine, VID and generation as a single immutable record. */
internal class MediaEngineProjection {
    private data class Record(val engine:java.lang.ref.WeakReference<Any>,val video:String?,val generation:Long,val playing:Boolean)
    @Volatile private var current:Record?=null
    fun get():Any?=current?.engine?.get()
    fun playing():Boolean=current?.let { it.engine.get()!=null && it.playing }==true
    @Synchronized fun setPlaying(playing:Boolean):Boolean {
        val old=current ?: return false
        if(old.playing==playing)return false
        current=old.copy(playing=playing)
        return true
    }
    fun changed(engine:Any,video:String?,generation:Long):Boolean {
        val old=current
        return MediaProjectionIdentity.changed(old?.engine?.get()!==engine,old?.video,video,old?.generation ?: -1L,generation)
    }
    @Synchronized fun commit(engine:Any,video:String?,generation:Long) {
        val old=current
        val changed=MediaProjectionIdentity.changed(old?.engine?.get()!==engine,old?.video,video,old?.generation ?: -1L,generation)
        if(!changed && old?.video==video && old?.generation==generation)return
        current=Record(java.lang.ref.WeakReference(engine),if(changed || video!=null)video else old?.video,generation,
            !changed && old?.playing==true)
    }
    @Synchronized fun clear():Boolean {
        val wasPlaying=playing()
        current=null
        return wasPlaying
    }
}
