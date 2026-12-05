package com.yagay.xhongguo.hooks
import java.lang.ref.WeakReference

/** Activity callback revision. Native onResume/onPause may synchronously
 * start another Activity; post-native work belongs only to its own revision. */
internal class ActivityLifecycleCore<O:Any> {
    class Ticket<O:Any>(owner:O) {
        private val owner=WeakReference(owner)
        fun owns(value:O?)=value!=null && owner.get()===value
    }
    private val revisions=RequestSlot<Ticket<O>>()
    private val active get()=revisions.current()
    fun resume(owner:O)=Ticket(owner).also { revisions.replace(it) }
    fun pause(owner:O,current:O?):Ticket<O>? {
        if(owner!==current)return null
        // Startup may create a page before its first resume. Only the
        // currently selected page can establish its pause revision.
        return resume(owner)
    }
    fun capture(owner:O,current:O?):Ticket<O>? {
        if(owner!==current)return null
        return active?.takeIf { it.owns(owner) } ?: resume(owner)
    }
    fun valid(ticket:Ticket<O>,current:O?)=active===ticket && ticket.owns(current)
    fun destroy(owner:O) { active?.takeIf { it.owns(owner) }?.let(revisions::finish) }
}
internal object LifecyclePortRouter {
    data class Port<E>(val id:String,val scoped:Boolean,val run:(E)->Unit)
    fun <E> dispatch(event:E,ports:List<Port<E>>,current:()->Boolean,isolate:(String,()->Unit)->Unit) {
        OrderedPortExecution.dispatch(ports,{it.id},{it.scoped || current()},false,isolate) { it.run(event) }
    }
}
