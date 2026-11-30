package com.yagay.xhongguo.hooks

/** Ordered, retryable settings execution. Failed consumers cannot starve
 * unrelated consumers or be treated as applied on the next identical snapshot. */
internal class SettingsExecutionCore<F:Any>(private val order:List<F>,private val dependencies:Map<F,Set<F>> = emptyMap()) {
    private val pending=linkedSetOf<F>()
    @Synchronized fun hasPending()=pending.isNotEmpty()
    @Synchronized fun apply(requested:Set<F>,run:(F)->Unit,failed:(F,Throwable)->Unit) {
        pending.addAll(requested)
        for(feature in order) {
            if(feature !in pending || dependencies[feature].orEmpty().any { it in pending })continue
            try {
                run(feature)
                pending.remove(feature)
            } catch(error:Exception) { failed(feature,error) }
            catch(error:LinkageError) { failed(feature,error) }
        }
    }
}
