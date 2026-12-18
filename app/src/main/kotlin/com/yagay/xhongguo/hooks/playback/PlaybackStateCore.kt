package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Native-independent playback state machine. All writes are serialized by
 * the caller's event loop. Readers see one immutable committed record.
 * A request is never proof of playback; old request tokens cannot commit. */
internal class PlaybackStateCore<O:Any,K:Any>(private val pageKind:K) {
    data class Record<O:Any,K:Any>(val engine:WeakReference<Any>,val owner:WeakReference<O>,
        val videoId:String?,val playing:Boolean,val generation:Long,val ownership:K)
    data class Request<O:Any>(val engine:WeakReference<Any>,val owner:WeakReference<O>,
        val videoId:String?,val token:Long)
    data class Change<O:Any,K:Any>(val before:Record<O,K>?,val after:Record<O,K>?)
    @Volatile var current:Record<O,K>?=null
        private set
    @Volatile var pending:Request<O>?=null
        private set
    private var serial=0L

    fun request(engine:Any,owner:O,video:String?):Request<O> {
        val r=Request(WeakReference(engine),WeakReference(owner),video,++serial)
        pending=r
        return r
    }
    fun matches(r:Request<O>)=pending===r && r.token==serial
    fun cancel(r:Request<O>?=pending) {
        if(r!=null && matches(r)) { pending=null;++serial }
    }
    fun confirm(r:Request<O>,video:String?):Change<O,K>? {
        if(!matches(r))return null
        val engine=r.engine.get() ?: return null
        val owner=r.owner.get() ?: return null
        val before=current
        cancel(r)
        if(before?.engine?.get()===engine && before.owner.get()===owner &&
            before.videoId==video && before.playing)return null
        val kind=if(before?.engine?.get()===engine && before.owner.get()===owner)before.ownership else pageKind
        return commit(engine,owner,video,kind,before)
    }
    fun transfer(engine:Any,owner:O?,video:String?,kind:K):Change<O,K>? {
        val before=current
        if(before?.engine?.get()===engine && before.owner.get()===owner &&
            before.videoId==video && before.playing && before.ownership==kind)return null
        cancel()
        return commit(engine,owner,video,kind,before)
    }
    private fun commit(engine:Any,owner:O?,video:String?,kind:K,before:Record<O,K>?):Change<O,K> {
        val generation=ConfirmedVideoIdentity.generation(before?.engine?.get(),before?.videoId,
            before?.generation,engine,video,++serial)
        val after=Record<O,K>(WeakReference<Any>(engine),WeakReference<O>(owner),video,true,generation,kind)
        current=after
        return Change(before,after)
    }
    /** A visible renderer may only move the exact committed session.
     * A pending request or a newer event invalidates the observation. */
    fun reownVisible(before:Record<O,K>,engine:Any,owner:O,video:String?,state:Int?):Change<O,K>? {
        if(current!==before || pending!=null || video.isNullOrBlank() || before.videoId!=video ||
            before.engine.get()!==engine || before.owner.get()===owner || (state!=1 && state!=2))return null
        return reown(engine,owner,state==1,before.ownership)
    }
    /** Only for an explicit gesture on the unique, physically verified renderer.
     * Missing SDK IDs never identify another decoder or authorize a queued request. */
    fun bindUnidentifiedGesture(before:Record<O,K>,visible:Any,owner:O,video:String?,state:Int?):Change<O,K>? {
        if(current!==before || pending!=null || before.videoId!=null || before.engine.get()!==visible ||
            (before.owner.get()===owner && video==null) || (state!=1 && state!=2) || (video!=null && video.isBlank()))return null
        val after=before.copy(owner=WeakReference(owner),playing=state==1,videoId=video,
            generation=if(video==null)before.generation else ++serial)
        current=after
        return Change(before,after)
    }
    fun reown(engine:Any,owner:O,playing:Boolean,kind:K):Change<O,K>? {
        val before=current ?: return null
        if(before.engine.get()!==engine)return null
        cancel()
        val after=before.copy(owner=WeakReference<O>(owner),playing=playing,ownership=kind)
        current=after
        return Change(before,after)
    }
    fun end(engine:Any,release:Boolean):Change<O,K>? {
        if(pending?.engine?.get()===engine)cancel()
        val before=current ?: return null
        if(before.engine.get()!==engine)return null
        val after=if(release)null else before.copy(playing=false)
        current=after
        return Change(before,after)
    }
    /** Raw committed owner, including a finishing page. Only terminal cleanup uses it. */
    fun ownsForRetirement(owner:O,engine:Any?):Boolean {
        val record=current ?: return false
        return engine!=null && record.engine.get()===engine && record.owner.get()===owner && current===record
    }
    fun ownerDestroyed(owner:O) {
        if(pending?.owner?.get()===owner)cancel()
        // Native audio can survive its owner; do not invent a release.
    }
}
