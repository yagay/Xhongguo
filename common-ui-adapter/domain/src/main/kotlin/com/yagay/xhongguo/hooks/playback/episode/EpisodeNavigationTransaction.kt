package com.yagay.xhongguo.hooks


/** One in-flight native episode selection. A completion can retire only
 * the exact request it received, even if native code starts another request. */
class EpisodeNavigationTransaction<T:Any>(private val gate:Gate=Gate()) {
    private val pending=com.yagay.hook.IdentitySlot<T>()
    class Gate {
        private class Claim(val owner:Any,val request:Any)
        private val claims=com.yagay.hook.IdentitySlot<Claim>()
        fun busy()=claims.current()!=null
        fun acquire(owner:Any,request:Any)=claims.begin(Claim(owner,request))
        fun release(owner:Any,request:Any) {
            claims.current()?.takeIf { it.owner===owner && it.request===request }?.let(claims::finish)
        }
    }
    companion object {
        val sharedGate=Gate()
        fun busy()=sharedGate.busy()
    }
    @Synchronized fun current():T?=pending.current()
    @Synchronized fun begin(request:T):Boolean {
        if(!gate.acquire(this,request))return false
        if(pending.begin(request))return true
        gate.release(this,request);return false
    }
    @Synchronized fun finish(request:T):Boolean {
        if(!pending.finish(request))return false
        gate.release(this,request)
        return true
    }
    @Synchronized fun reset() { pending.current()?.let { finish(it) } }

    /** Both native adapters use the same sampling schedule; the manager
     * may take an immediate baseline before the first delayed observation. */
    fun verify(tasks:EpochTaskGroup,request:T,immediate:Boolean=false,check:(Boolean)->Unit) {
        if(current()!==request)return
        tasks.cancel()
        val delays=if(immediate)longArrayOf(0L,650L,1700L,3600L,8000L) else longArrayOf(650L,1700L,3600L,8000L)
        for(delay in delays)tasks.postDelayed({if(current()===request)check(delay==8000L)},delay)
    }

    data class Destination(val seriesId:String?,val index:Int,val videoId:String) {
        fun matches(seriesId:String?,index:Int,videoId:String)=
            this.seriesId==seriesId && this.index==index && this.videoId==videoId
    }

    class Progress {
        private var identity:RenderBaselineIdentity?=null
        private var baseline=0L
        var delta:Long=0L
            private set
        fun reset() { identity=null;baseline=0L;delta=0L }

        fun observed(wrapper:Any,engine:Any,videoId:String?,generation:Long?,position:Long):Boolean {
            if(identity?.matchesDeferred(wrapper,engine,videoId,generation)!=true) {
                identity=RenderBaselineIdentity(wrapper,engine,videoId,generation)
                baseline=position;delta=0L
                return false
            }
            delta=position-baseline
            return delta>=250L
        }
    }
}
