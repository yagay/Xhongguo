package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** Latest model transaction per legacy receiver. Nested/new model binding
 * invalidates stale completion; a failed bind cannot publish its choice. */
class QualityBindingCore {
    class Binding internal constructor(model:Any?,val resolution:Any?,val revision:Any=Any(),receiver:Any?=null) {
        val model=WeakReference(model)
        val receiver=WeakReference(receiver)
    }
    private val entries=com.yagay.hook.WeakIdentityStore<Any,Binding>()
    private val pending=com.yagay.hook.WeakIdentityStore<Any,Binding>()
    @Synchronized fun begin(owner:Any,model:Any?,resolution:Any?):Binding {
        entries.remove(owner)
        return Binding(model,resolution).also { pending[owner]=it }
    }
    @Synchronized fun commit(owner:Any,ticket:Binding,receiver:Any?=owner):Boolean {
        if(pending[owner]!==ticket)return false
        pending.remove(owner)
        val model=ticket.model.get()
        if(model!=null && ticket.resolution!=null)entries[owner]=Binding(model,ticket.resolution,ticket.revision,receiver)
        return true
    }
    @Synchronized fun abort(owner:Any,ticket:Binding) {
        if(pending[owner]===ticket)pending.remove(owner)
    }
    @Synchronized fun bind(owner:Any,model:Any?,resolution:Any?) { commit(owner,begin(owner,model,resolution)) }
    @Synchronized fun bindIfIdle(owner:Any,model:Any?,resolution:Any?) {
        if(pending[owner]==null)bind(owner,model,resolution)
    }
    @Synchronized fun committed(owner:Any,ticket:Binding)=
        pending[owner]==null && entries[owner]?.revision===ticket.revision
    @Synchronized fun choice(owner:Any,liveModel:Any?):Any? {
        val b=pending[owner] ?: entries[owner] ?: return null
        val model=b.model.get() ?: return null
        return b.resolution.takeIf { liveModel==null || model===liveModel }
    }
    @Synchronized fun committedChoice(owner:Any,receiver:Any?,liveModel:Any?):Any? {
        if(receiver==null || pending[owner]!=null)return null
        val binding=entries[owner] ?: return null
        val model=binding.model.get() ?: return null
        return binding.resolution.takeIf { binding.receiver.get()===receiver && (liveModel==null || liveModel===model) }
    }
    data class Known(val owner:Any,val model:Any,val resolution:Any)
    @Synchronized fun snapshot()=entries.snapshot().mapNotNull { (owner,b)->
        val model=b.model.get();val resolution=b.resolution
        if(model==null || resolution==null)null else Known(owner,model,resolution)
    }
}
