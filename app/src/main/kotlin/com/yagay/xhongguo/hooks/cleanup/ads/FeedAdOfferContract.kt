package com.yagay.xhongguo.hooks

import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** The documented queue ingress on the dedicated app-owned FeedDraw manager.
 * Do not guess renamed methods, use broad ad classes, or touch a content queue. */
internal object FeedAdOfferContract {
    private const val OFFER = "offer\$ad_impl_hongguoRelease"

    fun select(manager: Class<*>, ad: Class<*>): Method? {
        if (!ad.isInterface) return null
        return manager.declaredMethods.singleOrNull { method ->
            method.name == OFFER && method.returnType == Void.TYPE &&
                method.parameterTypes.contentEquals(arrayOf(ad)) &&
                !Modifier.isStatic(method.modifiers) && !Modifier.isAbstract(method.modifiers) &&
                !method.isSynthetic && !method.isBridge
        }
    }
}
