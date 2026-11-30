package com.yagay.xhongguo.hooks

/** One reversible baseline per view. Reentrant reveals replace the active
 * revision while retaining the baseline captured before the first reveal. */
internal class PauseControlRestoreCore<V:Any,S:Any> {
    class Revision<S:Any> internal constructor(val baseline:S)
    private val active=WeakIdentityStore<V,Revision<S>>()

    fun reveal(view:V,capture:()->S):Revision<S> =
        Revision(active[view]?.baseline ?: capture()).also { active[view]=it }

    fun snapshot()=active.snapshot()
    fun valid(view:V,revision:Revision<S>)=active[view]===revision
    fun complete(view:V,revision:Revision<S>):Boolean {
        if(!valid(view,revision))return false
        active.remove(view)
        return true
    }
}
