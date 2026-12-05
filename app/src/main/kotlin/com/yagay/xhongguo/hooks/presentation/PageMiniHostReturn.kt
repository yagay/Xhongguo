package com.yagay.xhongguo.hooks

/** An overlay can disappear while native still holds its renderer. Only
 * proven native ownership determines whether its host may be detached. */
internal object PageMiniHostReturn {
    enum class Action(val canDetach:Boolean) { TRANSFER(false), REPAIR(true), DETACH(true), WAIT(false) }

    fun decide(current:Any?,mini:Any?,original:Any,owned:Boolean,live:Boolean,managerUsesMini:Boolean):Action {
        if(managerUsesMini)return Action.WAIT
        if(mini!=null && current===mini && live)return if(owned)Action.TRANSFER else Action.WAIT
        if(owned && current===original)return Action.REPAIR
        return Action.DETACH
    }

    /** A retry can complete the original expand; a retired request cannot launch a page. */
    class Expansion<T:Any> {
        class Request<T:Any>(val lease:T)
        var pending:Request<T>?=null
            private set
        fun begin(lease:T):Request<T>? {
            if(pending?.lease===lease)return null
            return Request(lease).also { pending=it }
        }
        fun finish(request:Request<T>):Boolean {
            if(pending!==request)return false
            pending=null
            return true
        }
        fun cancel() { pending=null }
    }
}
