package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeResolutionHardeningTest {
    open class Parent {
        fun stable(value:Int):String=value.toString()
    }
    class Child:Parent() {
        fun one(value:Long):Boolean=value>0
        fun two(value:Long):Boolean=value<0
        fun single(value:String):Int=value.length
    }
    @Test fun inheritedExactContract() {
        val m=ContractResolver.concreteInHierarchy(Child::class.java,"stable",String::class.java,Int::class.javaPrimitiveType!!)
        assertEquals(Parent::class.java,m?.declaringClass)
    }
    @Test fun ambiguousShapeNeverSelectsFirst() {
        assertNull(ContractResolver.uniqueShape(Child::class.java,Boolean::class.javaPrimitiveType!!,Long::class.javaPrimitiveType!!))
        assertEquals("single",ContractResolver.uniqueShape(Child::class.java,Int::class.javaPrimitiveType!!,String::class.java)?.name)
    }
    @Test fun badgeRouteMapsToExistingPreference() {
        assertEquals(setOf("player_control_home_red_dot"),com.yagay.xhongguo.FeatureTraceCatalog.routeFeatures(NativeMineBadgeAction.ROUTE))
    }
}
