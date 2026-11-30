package com.yagay.xhongguo.hooks

import java.util.concurrent.atomic.AtomicReference

/** One in-flight native episode selection. A completion can retire only
 * the exact request it received, even if native code starts another request. */
internal class EpisodeNavigationTransaction<T:Any> {
    private val pending=AtomicReference<T?>()
    fun current():T?=pending.get()
    fun begin(request:T)=pending.compareAndSet(null,request)
    fun finish(request:T)=pending.compareAndSet(request,null)
    fun reset() { pending.set(null) }

    data class Destination(val seriesId:String?,val index:Int,val videoId:String) {
        fun matches(seriesId:String?,index:Int,videoId:String)=
            this.seriesId==seriesId && this.index==index && this.videoId==videoId
    }

    class Progress {
        private var identity:RenderBaselineIdentity?=null
        private var baseline=0L

        fun observed(wrapper:Any,engine:Any,videoId:String?,generation:Long?,position:Long):Boolean {
            if(identity?.matchesDeferred(wrapper,engine,videoId,generation)!=true) {
                identity=RenderBaselineIdentity(wrapper,engine,videoId,generation)
                baseline=position
                return false
            }
            return position-baseline>=250L
        }
    }
}
