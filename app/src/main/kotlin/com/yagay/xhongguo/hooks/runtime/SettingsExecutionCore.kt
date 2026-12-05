package com.yagay.xhongguo.hooks

/** Ordered retryable subscribers. Nested publication supersedes an older
 * pass before another feature runs; the latest callback handles all pending
 * work. A failed subscriber is retried on the next publication, not spun. */
internal class SettingsExecutionCore<F:Any>(private val order:List<F>,private val dependencies:Map<F,Set<F>> = emptyMap()) {
    private data class Work<F>(val run:(F)->Unit,val failed:(F,Throwable)->Unit)
    private val pending=linkedSetOf<F>()
    private var running=false
    private var queued:Work<F>?=null
    private fun report(work:Work<F>,feature:F,error:Throwable) {
        // Diagnostics must not prevent unrelated subscribers from executing.
        try { work.failed(feature,error) } catch(_:Exception) {} catch(_:LinkageError) {}
    }
    @Synchronized fun hasPending()=pending.isNotEmpty()
    @Synchronized fun apply(requested:Set<F>,run:(F)->Unit,failed:(F,Throwable)->Unit) {
        pending.addAll(requested)
        queued=Work(run,failed)
        if(running)return
        running=true
        try {
            while(true) {
                val work=queued ?: break
                queued=null
                for(feature in order) {
                    if(queued!=null)break
                    if(feature !in pending || dependencies[feature].orEmpty().any { it in pending })continue
                    // Remove before invoking: a nested request for the same
                    // feature must remain pending for the newer revision.
                    pending.remove(feature)
                    try { work.run(feature) }
                    catch(error:Exception) { pending.add(feature);report(work,feature,error) }
                    catch(error:LinkageError) { pending.add(feature);report(work,feature,error) }
                }
            }
        } finally { running=false }
    }
}
