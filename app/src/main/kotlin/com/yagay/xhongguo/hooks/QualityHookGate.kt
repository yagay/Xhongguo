package com.yagay.xhongguo.hooks

/** A partial registration remains inert until its original contract completes. */
internal class QualityHookGate<T : Any> {
    private var installing:T?=null
    @Volatile private var active:T?=null

    @Synchronized fun claim(contract:T):Boolean {
        val current=installing
        if(current!=null)return current==contract
        installing=contract
        return true
    }

    @Synchronized fun publish(contract:T,complete:Boolean):Boolean {
        if(!complete || installing!=contract)return false
        active=contract
        return true
    }

    fun current():T?=active
    fun ready(contract:T)=active==contract
}
