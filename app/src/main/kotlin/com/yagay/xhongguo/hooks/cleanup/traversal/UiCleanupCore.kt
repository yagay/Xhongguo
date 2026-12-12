package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** One owner-bound reconciliation queue. A pass completing after a page
 * replacement or cancellation cannot arm retries for the replacement page. */
internal class UiCleanupCore<O:Any,R:Any>(capacity:Int) {
    class Pass<R:Any> internal constructor(val full:Boolean,val roots:List<R>)
    private val roots=DirtyRootQueue<R>(capacity)
    private var owner=WeakReference<O>(null)
    private var fullAt:Long?=null
    private var dirtyAt:Long?=null
    private var lastFullEnd=0L
    private var running:Pass<R>?=null
    private var fullAgain=false
    fun owns(value:O)=owner.get()===value
    private fun activate(value:O) {
        if(owns(value))return
        cancel()
        owner=WeakReference(value)
    }
    fun cancel() {
        owner.clear();fullAt=null;dirtyAt=null;lastFullEnd=0L
        running=null;fullAgain=false;roots.clear()
    }
    fun hint(value:O,now:Long,eventDriven:Boolean=false) {
        activate(value)
        if(running?.full==true || fullAt!=null)return
        // Layout is not semantic invalidation: progress, subtitles and video
        // rendering can all produce continuous global layout callbacks.
        if(eventDriven && lastFullEnd!=0L)return
        fullAt=UiCleanupTiming.layoutDeadline(now,lastFullEnd)
    }
    fun full(value:O,now:Long) {
        activate(value)
        requestFull(now)
    }
    private fun requestFull(now:Long) {
        if(running?.full==true) { fullAgain=true;return }
        val due=maxOf(now+100L,lastFullEnd+1000L)
        fullAt=minOf(fullAt ?: due,due)
    }
    fun dirty(value:O,root:R,now:Long,eventDriven:Boolean=false,covers:(R,R)->Boolean) {
        activate(value)
        if(!roots.offer(root,covers)) {
            roots.clear();dirtyAt=null
            requestFallback(now,eventDriven);return
        }
        if(dirtyAt==null)dirtyAt=now+80L
    }
    // Only real overflow / incomplete recognition warrants a safety scan.
    // Do not let a steady stream of local events promote itself every second.
    private fun requestFallback(now:Long,eventDriven:Boolean) {
        if(!eventDriven || lastFullEnd==0L) { requestFull(now);return }
        if(running?.full==true || fullAt!=null)return
        fullAt=maxOf(now+100L,lastFullEnd+15_000L)
    }
    fun nextAt()=UiCleanupTiming.nextAt(fullAt,dirtyAt)
    fun begin(value:O,now:Long,eventDriven:Boolean=false):Pass<R>? {
        if(!owns(value) || running!=null || now<(nextAt() ?: return null))return null
        val full=fullAt?.let { now>=it }==true
        val pass=if(full) {
            fullAt=null;dirtyAt=null;roots.clear()
            Pass<R>(true,emptyList())
        } else {
            dirtyAt=null
            Pass(false,roots.take(if(eventDriven)1 else 4))
        }
        running=pass
        return pass
    }
    fun finish(pass:Pass<R>,now:Long,retry:Boolean,eventDriven:Boolean=false) {
        if(running!==pass)return
        running=null
        if(pass.full) {
            lastFullEnd=now
            if(fullAgain || retry) {
                fullAgain=false
                fullAt=maxOf(fullAt ?: 0L,lastFullEnd+1000L)
            }
        } else {
            if(retry)requestFallback(now,eventDriven)
        }
        if(!roots.isEmpty() && dirtyAt==null)dirtyAt=now+(if(eventDriven)48L else 32L)
    }
    fun retire(pass:Pass<R>) { if(running===pass)cancel() }
}
