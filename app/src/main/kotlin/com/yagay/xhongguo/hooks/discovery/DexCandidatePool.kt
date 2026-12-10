package com.yagay.xhongguo.hooks

/** Bounded candidate aggregation across all split DEX files. A role with
 * incomplete evidence cannot publish candidates from only part of the APK. */
internal class DexCandidatePool<T:Any>(val id:String,private val limit:Int,
    private val extract:(DexSignatureIndex.Inventory)->Iterable<T>) {
    private val candidates=linkedSetOf<T>()
    fun values():Set<T> = candidates
    fun collect(inventory:DexSignatureIndex.Inventory,failed:MutableSet<String>) {
        if(id in failed) { candidates.clear();return }
        for(value in extract(inventory)) {
            candidates.add(value)
            if(candidates.size>limit) {
                failed.add(id);candidates.clear();return
            }
        }
    }
    fun size()=candidates.size
    // Diagnostic only: never choose the first ambiguous target.
    fun diagnosticCandidates():String=candidates.asSequence().take(8)
        .map { it.toString().replace('\n',' ').replace('\r',' ').take(200) }.joinToString(" ; ")
    fun unique(failed:Set<String>,validate:(T)->Boolean):T? =
        if(id in failed)null else candidates.singleOrNull()?.takeIf(validate)
}
