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
    fun hint(value:O,now:Long) {
        activate(value)
        if(running?.full==true || fullAt!=null)return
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
    fun dirty(value:O,root:R,now:Long,covers:(R,R)->Boolean) {
        activate(value)
        if(!roots.offer(root,covers)) {
            roots.clear();dirtyAt=null
            requestFull(now);return
        }
        if(dirtyAt==null)dirtyAt=now+80L
    }
    fun nextAt()=UiCleanupTiming.nextAt(fullAt,dirtyAt)
    fun begin(value:O,now:Long):Pass<R>? {
        if(!owns(value) || running!=null || now<(nextAt() ?: return null))return null
        val full=fullAt?.let { now>=it }==true
        val pass=if(full) {
            fullAt=null;dirtyAt=null;roots.clear()
            Pass<R>(true,emptyList())
        } else {
            dirtyAt=null
            Pass(false,roots.take(4))
        }
        running=pass
        return pass
    }
    fun finish(pass:Pass<R>,now:Long,retry:Boolean) {
        if(running!==pass)return
        running=null
        if(pass.full) {
            lastFullEnd=now
            if(fullAgain || retry) {
                fullAgain=false
                fullAt=maxOf(fullAt ?: 0L,lastFullEnd+1000L)
            }
        } else {
            if(retry)requestFull(now)
        }
        if(!roots.isEmpty() && dirtyAt==null)dirtyAt=now+32L
    }
    fun retire(pass:Pass<R>) { if(running===pass)cancel() }
}
