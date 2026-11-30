package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Read an existing host field without invoking a lazy factory. A verified
 * legacy accessor is only used for receivers outside the resolved field owner.
 * A null field value is authoritative, never a reason to invoke a getter. */
internal class NativeHostRead(private val field:Field?,private val auditedFallback:Method?=null) {
    init {
        require(field==null || !Modifier.isStatic(field.modifiers))
        require(auditedFallback==null || (auditedFallback.parameterCount==0 &&
            !Modifier.isStatic(auditedFallback.modifiers)))
    }
    fun canRead(receiver:Any):Boolean = field?.declaringClass?.isInstance(receiver)==true ||
        auditedFallback?.declaringClass?.isInstance(receiver)==true
    operator fun invoke(receiver:Any):Any? {
        if(field!=null && field.declaringClass.isInstance(receiver))return field.get(receiver)
        val method=auditedFallback ?: return null
        if(!method.declaringClass.isInstance(receiver))return null
        return method.invoke(receiver)
    }
}
