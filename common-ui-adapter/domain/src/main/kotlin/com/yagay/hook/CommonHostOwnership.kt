package com.yagay.hook

/** A read failure is not evidence that a renderer is detached. */
object CommonHostOwnership {
    enum class State { HELD, DETACHED, UNKNOWN }
    @JvmStatic fun state(hostKnown:Boolean,host:Any?,expected:Any,
                         engine:()->Pair<Boolean,Any?>,released:(Any)->Boolean?):State {
        if(!hostKnown)return State.UNKNOWN
        if(host!==expected)return State.DETACHED
        val (known,value)=engine()
        if(!known || value==null)return State.UNKNOWN
        return when(released(value)){true->State.DETACHED;false->State.HELD;null->State.UNKNOWN}
    }
}
