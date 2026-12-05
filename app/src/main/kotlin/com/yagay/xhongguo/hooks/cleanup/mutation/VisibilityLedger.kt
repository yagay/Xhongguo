package com.yagay.xhongguo.hooks

/** One state machine for all reversible visibility claims, independent of
 * Android widgets. Main-thread confinement is enforced at the UI port. */
internal class VisibilityLedger<V:Any>(private val visible:Int,
    private val resolve:(Int,Collection<Int>)->Int) {
    private data class Record(val desired:Int,val claims:Map<String,Int>)
    data class Released(val restore:Int?)
    private val records=WeakIdentityStore<V,Record>()
    private val membership=WeakOwnerIndex<V>()
    private val releasing=WeakIdentityStore<V,Record>()
    fun owns(view:V)=records[view]?.claims?.isNotEmpty()==true
    fun owns(view:V,owner:String)=records[view]?.claims?.containsKey(owner)==true
    fun desired(view:V)=records[view]?.desired
    fun active(owner:String)=membership.active(owner)
    fun snapshot(owner:String)=membership.snapshot(owner)
    private fun effective(r:Record)=resolve(r.desired,r.claims.values)
    fun claim(view:V,owner:String,constraint:Int,desired:Int):Int {
        val before=records[view] ?: Record(desired,emptyMap())
        if(before.claims[owner]==constraint && releasing[view]!==before)return effective(before)
        val after=before.copy(claims=before.claims+(owner to constraint))
        records[view]=after
        membership.add(owner,view)
        return effective(after)
    }
    fun hostRequested(view:V,desired:Int):Int? {
        val before=records[view] ?: return null
        val after=if(before.desired==desired)before else before.copy(desired=desired)
        records[view]=after
        return effective(after)
    }
    fun release(view:V,owner:String,actual:Int,apply:(Int)->Boolean={true}):Released? {
        val before=records[view] ?: return null
        if(owner !in before.claims || releasing.containsKey(view))return null
        val after=before.copy(claims=before.claims-owner)
        // Retain the original claim until the native setter confirms its result.
        // Reentrant claims/host changes invalidate the prepared restoration.
        val restore=if(after.claims.isNotEmpty() || actual!=visible)effective(after) else null
        releasing[view]=before
        try {
            if(restore!=null && !apply(restore))return null
            if(records[view]!==before)return null
            membership.remove(owner,view)
            if(after.claims.isEmpty())records.remove(view) else records[view]=after
            return Released(restore)
        } finally { releasing.remove(view) }
    }
}
