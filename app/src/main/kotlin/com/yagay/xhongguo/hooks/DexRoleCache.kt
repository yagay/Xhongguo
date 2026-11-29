package com.yagay.xhongguo.hooks

/** A role's complete scan and live signature validation are independent of
 * unrelated roles. Only the prepare controller depends on a selector. */
internal object DexRoleCache {
    val roles=setOf("gesture","popup","selector","controller","prepared","menu-layout","live-feed","sidebar","model-binding")
    fun reusable(completed:Set<String>,invalid:Set<String>):Set<String> {
        val result=(completed intersect roles)-invalid
        return if("selector" !in result)result-"controller" else result
    }
    fun requested(reusable:Set<String>,hasMenuOwner:Boolean,hasHostOwner:Boolean=true):Set<String> =
        (roles-reusable).let { if(hasMenuOwner)it else it-"menu-layout" }
            .let { if(hasHostOwner)it else it-"model-binding" }
}
