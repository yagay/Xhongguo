package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeMethodRoleTest {
    interface Player { fun radio(value:Boolean) }
    class Impl:Player {
        var value=false
        override fun radio(value:Boolean) { this.value=value }
    }
    @Test fun interfaceInvocationIsNotAnAbstractHookTarget() {
        val bool=Boolean::class.javaPrimitiveType!!
        val method=NativeMethodRole.interfaceDispatch(Player::class.java,"radio",Void.TYPE,bool)
        val impl=Impl()
        method.invoke(impl,true)
        assertTrue(impl.value)
        assertTrue(runCatching { NativeMethodRole.concrete(Player::class.java,"radio",Void.TYPE,bool) }.isFailure)
        assertTrue(runCatching { NativeMethodRole.interfaceDispatch(Impl::class.java,"radio",Void.TYPE,bool) }.isFailure)
        NativeMethodRole.concrete(Impl::class.java,"radio",Void.TYPE,bool).invoke(impl,false)
        assertFalse(impl.value)
    }
}
