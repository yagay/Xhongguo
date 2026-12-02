package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** One pause reveal revision per exact page and playback generation.
 * Both deferred scans and retries must own the same ticket. */
internal class PauseUiStateCore<O:Any> {
    class Ticket<O:Any>(owner:O,val generation:Long,val paused:Boolean) {
        private val owner=WeakReference(owner)
        fun matches(value:O?,generation:Long)=value!=null && owner.get()===value && this.generation==generation
        fun sameSession(other:Ticket<O>)=matches(other.owner.get(),other.generation)
    }
    @Volatile var paused=false
        private set
    private var ticket:Ticket<O>?=null
    var pending=false
        private set
    fun current()=ticket
    fun update(owner:O?,generation:Long,paused:Boolean,enabled:Boolean,force:Boolean=false):Ticket<O>? {
        this.paused=paused
        if(owner==null || !enabled) { cancel();return null }
        val old=ticket
        if(!force && old!=null && old.matches(owner,generation) && old.paused==paused)return null
        return Ticket(owner,generation,paused).also { ticket=it;pending=true }
    }
    fun valid(expected:Ticket<O>,owner:O?,generation:Long)=ticket===expected && expected.matches(owner,generation)
    fun applied(expected:Ticket<O>):Boolean {
        if(ticket!==expected)return false
        pending=false;return true
    }
    fun cancel() { ticket=null;pending=false }
}
