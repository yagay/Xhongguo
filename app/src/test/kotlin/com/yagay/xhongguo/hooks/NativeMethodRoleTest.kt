package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeMethodRoleTest {
    interface Player { fun radio(value:Boolean) }
    class Impl:Player {
        var value=false
        override fun radio(value:Boolean) { this.value=value }
    }
    class SettingsPage {
        companion object {
            @JvmStatic fun ordered(controller:String,page:String):List<String> = listOf(controller,page)
        }
        fun instance(controller:String,page:String):List<String> = listOf(controller,page)
    }
    @Test fun staticProducerHasIndependentExactRole() {
        val owner=SettingsPage::class.java
        val args=arrayOf(String::class.java,String::class.java)
        assertTrue(runCatching { NativeMethodRole.concrete(owner,"ordered",List::class.java,*args) }.isFailure)
        val method=NativeMethodRole.staticConcrete(owner,"ordered",List::class.java,*args)
        assertEquals(listOf("controller","settings_root"),method.invoke(null,"controller","settings_root"))
        assertTrue(runCatching { NativeMethodRole.staticConcrete(owner,"instance",List::class.java,*args) }.isFailure)
        assertTrue(runCatching { NativeMethodRole.staticConcrete(owner,"ordered",String::class.java,*args) }.isFailure)
        assertNotNull(NativeMethodRole.concrete(owner,"instance",List::class.java,*args))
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
