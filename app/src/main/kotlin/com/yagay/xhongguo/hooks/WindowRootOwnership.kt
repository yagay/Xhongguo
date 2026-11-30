package com.yagay.xhongguo.hooks

/** Keep app-owned transient windows unless the native context or token
 * proves that the window belongs to a different Activity. */
internal object WindowRootOwnership {
    fun belongs(owner:Any,contextOwner:Any?,isDecor:Boolean,token:Any?,ownerToken:Any?,foreignTokens:List<Any>):Boolean {
        if(isDecor)return true
        if(contextOwner!=null)return contextOwner===owner
        if(token==null || token===ownerToken)return true
        return foreignTokens.none { it===token }
    }
}
