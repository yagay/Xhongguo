package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong

/** Media inputs belong to the exact confirmed playback revision. Native
 * callbacks may run on a worker, and a single decoder can be reused for
 * another video before that callback reaches the main looper. */
internal class VideoShopMediaOwners {
    companion object { val shared=VideoShopMediaOwners() }
    enum class Role { CONTEXT, CONTROLLER, LAYER }
    class Ticket internal constructor(val role:Role,candidate:Any,identity:NativePlaybackSession.Identity,
                                      internal val order:Long) {
        private val receiver=WeakReference(candidate)
        private val engine=WeakReference(identity.engine)
        private val owner=WeakReference(identity.owner)
        private val hadOwner=identity.owner!=null
        private val generation=identity.generation
        private val video=identity.videoId
        private val ownership=identity.ownership
        fun receiverFor(expected:NativePlaybackSession.Identity?=null):Any? {
            val candidate=receiver.get() ?: return null
            val decoder=engine.get() ?: return null
            val page=owner.get()
            if(hadOwner && page==null)return null
            val actual=NativePlaybackSession.identity(decoder) ?: return null
            if(!DisplayIdentityPolicy.same(decoder,generation,video,page,ownership,
                    actual.engine,actual.generation,actual.videoId,actual.owner,actual.ownership))return null
            if(expected!=null && !DisplayIdentityPolicy.same(decoder,generation,video,page,ownership,
                    expected.engine,expected.generation,expected.videoId,expected.owner,expected.ownership))return null
            if(NativePlaybackSession.boundEngine(candidate)!==decoder || !PlaybackDisplaySnapshot.valid(actual))return null
            return candidate
        }
    }
    private val slots=java.util.EnumMap<Role,Ticket>(Role::class.java)
    private val sequence=AtomicLong()
    private val accepted=java.util.EnumMap<Role,Long>(Role::class.java)
    private var clearedThrough=0L
    private fun role(candidate:Any):Role?=when {
        NativeMetadataAccess.extendsType(candidate.javaClass,NativeHookContract.CONTEXT)->Role.CONTEXT
        NativeMetadataAccess.extendsType(candidate.javaClass,NativeHookContract.CONTROLLER)->Role.CONTROLLER
        NativeMetadataAccess.extendsType(candidate.javaClass,NativeHookContract.LAYER)->Role.LAYER
        else->null
    }
    fun capture(candidate:Any?):Ticket?=captureAt(candidate,sequence.incrementAndGet())
    private fun captureAt(candidate:Any?,order:Long):Ticket? {
        if(candidate==null)return null
        val role=role(candidate) ?: return null
        val engine=NativePlaybackSession.engine() ?: return null
        val identity=NativePlaybackSession.identity(engine) ?: return null
        if(NativePlaybackSession.boundEngine(candidate)!==engine || !PlaybackDisplaySnapshot.valid(identity))return null
        return Ticket(role,candidate,identity,order)
    }
    /** A layer derived from a context is evidence from that same observation,
     * not a newer independent native callback. */
    fun captureRelated(parent:Ticket,candidate:Any?):Ticket? {
        if(parent.receiverFor()==null || synchronized(this) { slots[parent.role]!==parent })return null
        return captureAt(candidate,parent.order)?.takeIf { it.role==Role.LAYER && parent.receiverFor()!=null }
    }
    fun publish(ticket:Ticket):Boolean {
        val candidate=ticket.receiverFor() ?: return false
        synchronized(this) {
            if(ticket.order<=clearedThrough || (accepted[ticket.role] ?: 0L)>=ticket.order)return false
            accepted[ticket.role]=ticket.order
            slots[ticket.role]=ticket
        }
        if(ticket.receiverFor()!==candidate) {
            synchronized(this) { if(slots[ticket.role]===ticket)slots.remove(ticket.role) }
            return false
        }
        if(synchronized(this) { slots[ticket.role]!==ticket })return false
        FeatureTrace.featureBatched("system_media_playback",FeatureTrace.Stage.OBSERVED,
            ticket.role.name,"videoshop-owner-observed")
        return true
    }
    fun read(role:Role,expected:NativePlaybackSession.Identity?=null):Any? {
        val ticket=synchronized(this) { slots[role] } ?: return null
        val receiver=ticket.receiverFor()
        if(receiver==null) {
            synchronized(this) { if(slots[role]===ticket)slots.remove(role) }
            return null
        }
        // A retired caller asking for an older revision must not evict a
        // newer, still-valid observation from the common registry.
        return receiver.takeIf { (expected==null || ticket.receiverFor(expected)===it) &&
            synchronized(this) { slots[role]===ticket } }
    }
    @Synchronized fun clear() { clearedThrough=sequence.get();slots.clear();accepted.clear() }
}
