package com.yagay.xhongguo.hooks

import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Separate hookable concrete methods from interface dispatch roles.
 * An abstract interface declaration is a valid reflective invocation on a
 * live implementation, but cannot be used as a physical hook target. */
internal object NativeMethodRole {
    private fun verified(owner:Class<*>,name:String,result:Class<*>,args:Array<out Class<*>>,dispatch:Boolean):Method {
        val method=owner.getDeclaredMethod(name,*args)
        require(method.returnType==result && !Modifier.isStatic(method.modifiers) &&
            !method.isBridge && !method.isSynthetic)
        if(dispatch)require(owner.isInterface && Modifier.isPublic(method.modifiers))
        else require(!Modifier.isAbstract(method.modifiers))
        method.isAccessible=true
        return method
    }
    fun concrete(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        verified(owner,name,result,args,false)
    fun interfaceDispatch(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        verified(owner,name,result,args,true)
}
