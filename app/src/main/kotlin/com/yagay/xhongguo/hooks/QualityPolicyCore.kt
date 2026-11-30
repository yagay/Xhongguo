package com.yagay.xhongguo.hooks

/** Atomic policy snapshot shared by play, preload and observed stream evidence.
 * Reset the repository before publishing a new policy revision. */
internal class QualityPolicyCore(initial:Int) {
    data class Revision(val mode:Int,val epoch:Long)
    @Volatile private var revision=Revision(initial,0L)
    fun current()=revision
    fun valid(expected:Revision)=revision===expected
    @Synchronized fun update(mode:Int,reset:(Long)->Unit):Boolean {
        val old=revision
        if(old.mode==mode)return false
        val next=Revision(mode,old.epoch+1)
        reset(next.epoch)
        revision=next
        return true
    }
}
