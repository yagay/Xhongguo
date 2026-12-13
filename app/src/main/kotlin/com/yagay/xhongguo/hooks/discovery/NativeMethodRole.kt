package com.yagay.xhongguo.hooks

import java.lang.reflect.Method

/** Separate hookable concrete methods from interface dispatch roles.
 * An abstract interface declaration is a valid reflective invocation on a
 * live implementation, but cannot be used as a physical hook target. */
internal object NativeMethodRole {
    private fun verified(owner:Class<*>,name:String,result:Class<*>,args:Array<out Class<*>>,dispatch:Boolean):Method =
        requireNotNull(ContractResolver.verifiedDeclared(owner,name,result,args,dispatch)) { "Unverified native role: "+owner.name+"#"+name }
    fun concrete(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        verified(owner,name,result,args,false)
    fun staticConcrete(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        requireNotNull(ContractResolver.verifiedStatic(owner,name,result,args)) { "Unverified native static role: "+owner.name+"#"+name }
    fun interfaceDispatch(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>)=
        verified(owner,name,result,args,true)
}
