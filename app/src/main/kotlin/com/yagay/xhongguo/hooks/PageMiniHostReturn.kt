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
}
