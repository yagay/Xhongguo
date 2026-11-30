package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** One record per navigation route, not independent owner/engine fields.
 * Native transition and render leases still own their respective transactions. */
internal class ContinuityNavigationEvidence<A:Any> {
    private data class Binding<T:Any>(val owner:WeakReference<T>,val engine:WeakReference<Any>,val at:Long)
    private var drawer:Binding<A>?=null
    private var detail:Binding<Any>?=null
    fun openDrawer(owner:A,engine:Any?,at:Long) { drawer=Binding(WeakReference(owner),WeakReference(engine),at) }
    fun drawerOwner():A?=drawer?.owner?.get()
    fun drawerEngine():Any?=drawer?.engine?.get()
    fun clearDrawer() { drawer=null }
    fun openDetail(owner:Any,engine:Any) { detail=Binding(WeakReference(owner),WeakReference(engine),0L) }
    fun detailOwner():Any?=detail?.owner?.get()
    fun detailEngine():Any?=detail?.engine?.get()
    fun clearDetail() { detail=null }
}
