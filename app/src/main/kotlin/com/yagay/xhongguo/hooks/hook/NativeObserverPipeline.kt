package com.yagay.xhongguo.hooks

/** One native invocation for all observers; no publication on native failure. */
internal object NativeObserverPipeline {
    fun <C,R> invoke(observers:List<Pair<String,(C)->(() -> Unit)?>>,context:C,
                     captureGuard:(String,()->(() -> Unit)?)->(() -> Unit)?,
                     publishGuard:(String,()->Unit)->Unit,native:()->R):R {
        // Retain the original observer contract for callers that need no result.
        val converted=observers.map { (key,observer)->key to { c:C->
            val after=captureGuard(key) { observer(c) }
            after?.let { work->{ _:R->work() } }
        } }
        return invokeResult(converted,context,{ _,work->work() },publishGuard,native)
    }

    fun <C,R> invokeResult(observers:List<Pair<String,(C)->((R)->Unit)?>>,context:C,
                          captureGuard:(String,()->((R)->Unit)?)->((R)->Unit)?,
                          publishGuard:(String,()->Unit)->Unit,native:()->R):R {
        if(observers.isEmpty())return native()
        if(observers.size==1) {
            val (key,observer)=observers[0]
            val after=captureGuard(key) { observer(context) }
            val result=native()
            if(after!=null)publishGuard(key) { after(result) }
            return result
        }
        val pending=ArrayList<Pair<String,(R)->Unit>>(observers.size)
        for((key,observer) in observers) {
            val after=captureGuard(key) { observer(context) }
            if(after!=null)pending.add(key to after)
        }
        val result=native()
        for(index in pending.indices.reversed()) {
            val (key,after)=pending[index]
            publishGuard(key) { after(result) }
        }
        return result
    }
}
