package com.yagay.xhongguo.hooks

/** One conservative detach decision for page and manager adapters. Missing
 * reflective evidence must not be confused with an observed null host. */
internal object NativeHostOwnership {
    enum class State { HELD, DETACHED, UNKNOWN }
    fun state(host:NativeHostRead.Observation,expected:Any,
              engine:()->NativeHostRead.Observation,released:(Any)->Boolean?):State {
        if(host !is NativeHostRead.Observation.Known)return State.UNKNOWN
        if(host.value!==expected)return State.DETACHED
        val decoder=engine() as? NativeHostRead.Observation.Known ?: return State.UNKNOWN
        val live=decoder.value ?: return State.UNKNOWN
        return when(released(live)) {
            true -> State.DETACHED
            false -> State.HELD
            null -> State.UNKNOWN
        }
    }
    fun state(host:NativeHostRead,engine:NativeHostRead,wrapper:Any,expected:Any):State =
        state(host.observe(wrapper),expected,{engine.observe(wrapper)}) {
            NativeMetadataAccess.call(it,"isReleased") as? Boolean
        }
    fun mayDetach(host:NativeHostRead,engine:NativeHostRead,wrapper:Any,expected:Any)=
        state(host,engine,wrapper,expected)==State.DETACHED
}
