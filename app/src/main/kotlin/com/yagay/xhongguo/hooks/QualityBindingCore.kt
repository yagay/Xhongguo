package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Latest model transaction per legacy receiver. Nested/new model binding
 * invalidates stale completion; a failed bind cannot publish its choice. */
internal class QualityBindingCore {
    class Binding internal constructor(model:Any?,val resolution:Any?) {
        val model=WeakReference(model)
    }
    private val entries=WeakIdentityStore<Any,Binding>()
    private val pending=WeakIdentityStore<Any,Binding>()
    @Synchronized fun begin(owner:Any,model:Any?,resolution:Any?):Binding {
        entries.remove(owner)
        return Binding(model,resolution).also { pending[owner]=it }
    }
    @Synchronized fun commit(owner:Any,ticket:Binding):Boolean {
        if(pending[owner]!==ticket)return false
        pending.remove(owner)
        if(ticket.model.get()!=null && ticket.resolution!=null)entries[owner]=ticket
        return true
    }
    @Synchronized fun abort(owner:Any,ticket:Binding) {
        if(pending[owner]===ticket)pending.remove(owner)
    }
    @Synchronized fun bind(owner:Any,model:Any?,resolution:Any?) { commit(owner,begin(owner,model,resolution)) }
    @Synchronized fun remove(owner:Any) { pending.remove(owner);entries.remove(owner) }
    @Synchronized fun choice(owner:Any,liveModel:Any?):Any? {
        val b=pending[owner] ?: entries[owner] ?: return null
        val model=b.model.get() ?: return null
        return b.resolution.takeIf { liveModel==null || model===liveModel }
    }
    data class Known(val owner:Any,val model:Any,val resolution:Any)
    @Synchronized fun snapshot()=entries.snapshot().mapNotNull { (owner,b)->
        val model=b.model.get();val resolution=b.resolution
        if(model==null || resolution==null)null else Known(owner,model,resolution)
    }
}
