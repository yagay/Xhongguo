package com.yagay.xhongguo.hooks

/** Serialized retirement of module-owned native mutations. A failed restore
 * remains pending; a new mutation cannot jump over it. Main-thread port. */
internal class SurfaceRestorationCore<T:Any> {
    private val pending=ArrayList<T>()
    private var draining=false
    fun offer(value:T) { if(pending.none { it===value })pending.add(value) }
    fun drain(restore:(T)->Boolean):Boolean {
        if(draining)return false
        draining=true
        try {
            while(pending.isNotEmpty()) {
                val next=pending.first()
                if(!restore(next))return false
                pending.removeAt(0)
            }
            return true
        } finally { draining=false }
    }
}
