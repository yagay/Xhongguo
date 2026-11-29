package com.yagay.xhongguo.hooks

/** Observers share exactly one native invocation; no publication on native failure. */
internal object NativeObserverPipeline {
    fun <C,R> invoke(observers:List<Pair<String,(C)->(() -> Unit)?>>,context:C,
                     captureGuard:(String,()->(() -> Unit)?)->(() -> Unit)?,
                     publishGuard:(String,()->Unit)->Unit,native:()->R):R {
        if(observers.isEmpty())return native()
        if(observers.size==1) {
            val (key,observer)=observers[0]
            val after=captureGuard(key) { observer(context) }
            val result=native()
            if(after!=null)publishGuard(key,after)
            return result
        }
        val pending=ArrayList<Pair<String,()->Unit>>(observers.size)
        for((key,observer) in observers) {
            val after=captureGuard(key) { observer(context) }
            if(after!=null)pending.add(key to after)
        }
        val result=native()
        for(index in pending.indices.reversed()) {
            val (key,after)=pending[index]
            publishGuard(key,after)
        }
        return result
    }
}
