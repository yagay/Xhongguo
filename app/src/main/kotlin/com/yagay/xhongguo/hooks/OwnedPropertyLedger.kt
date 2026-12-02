package com.yagay.xhongguo.hooks

/** Main-thread scalar property leases. Host updates become the baseline; a
 * retired owner cannot restore over another owner. Exact revision completion
 * prevents reentrant callbacks or delayed restores from removing a new claim. */
internal class OwnedPropertyLedger<V:Any,T:Any>(private val read:(V)->T,
    private val write:(V,T)->Unit,private val schedule:((()->Unit)->Unit)?=null) {
    private data class Record<T:Any>(val original:T,val applied:T,val owners:Map<String,T>,val before:T)
    private val records=WeakIdentityStore<V,Record<T>>()
    private val pending=WeakIdentityStore<V,Record<T>>()
    fun keys(owner:String)=records.snapshot().filter { owner in it.second.owners }.map { it.first }
    fun active(owner:String)=keys(owner).isNotEmpty()
    fun baseline(view:V):T {
        val now=read(view);val old=records[view] ?: return now
        return nativeBaseline(now,old)
    }
    private fun nativeBaseline(now:T,record:Record<T>):T =
        if(record.owners.isEmpty() && now==record.before)record.original
        else ReversibleFieldPolicy.baseline(now,record.original,record.applied)
    fun claim(view:V,owner:String,value:T) {
        val now=read(view);val old=records[view]
        val original=old?.let { nativeBaseline(now,it) } ?: now
        val owners=LinkedHashMap(old?.owners.orEmpty());owners[owner]=value
        val next=Record(original,owners.values.last(),owners.toMap(),now)
        pending.remove(view);records[view]=next
        publish(view,next)
    }
    fun release(view:V,owner:String) {
        val old=records[view] ?: return
        if(owner !in old.owners)return
        val now=read(view)
        val original=nativeBaseline(now,old)
        val owners=LinkedHashMap(old.owners);owners.remove(owner)
        val next=Record(original,owners.values.lastOrNull() ?: original,owners.toMap(),now)
        pending.remove(view);records[view]=next
        publish(view,next)
    }
    private fun publish(view:V,record:Record<T>) {
        try { apply(view,record) }
        catch(error:Exception) { retry(view,record);throw error }
        catch(error:LinkageError) { retry(view,record);throw error }
    }
    private fun apply(view:V,record:Record<T>) {
        if(records[view]!==record)return
        val current=read(view)
        if(record.owners.isEmpty() && current!=record.before && current!=record.applied) {
            // A newer native write must not be overwritten by an old retry.
            records.removeIfSame(view,record);return
        }
        if(current!=record.applied)write(view,record.applied)
        if(records[view]!==record)return
        check(read(view)==record.applied) { "Property write not confirmed" }
        if(record.owners.isEmpty())records.removeIfSame(view,record)
    }
    private fun retry(view:V,record:Record<T>) {
        val post=schedule ?: return
        if(records[view]!==record || pending[view]===record)return
        pending[view]=record
        val ref=java.lang.ref.WeakReference(view)
        fun attempt(left:Int) { post {
            val target=ref.get()
            if(target!=null && records[target]===record && pending[target]===record) {
                val ok=try { apply(target,record);true } catch(_:Exception) { false } catch(_:LinkageError) { false }
                if(ok || left==1)pending.removeIfSame(target,record) else attempt(left-1)
            }
        } }
        attempt(3)
    }
}
