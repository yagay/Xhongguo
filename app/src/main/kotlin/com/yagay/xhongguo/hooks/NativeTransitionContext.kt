package com.yagay.xhongguo.hooks

/** Exact synchronous native reset scope. Never infer transition from a
 * gesture alone or leak evidence across native handler calls. */
internal object NativeTransitionContext {
    private val current=ThreadLocal<Any>()
    fun matches(engine:Any?):Boolean=engine!=null && current.get()===engine
    fun <T> withOldEngine(engine:Any?,block:()->T):T {
        val prior=current.get()
        if(engine==null)current.remove() else current.set(engine)
        try { return block() }
        finally { if(prior==null)current.remove() else current.set(prior) }
    }
}
