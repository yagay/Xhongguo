package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method

/** Shared raw member inventory. Each resolver retains its own exact type,
 * ambiguity and accessibility policy. Bounded and process-local. */
internal object ClassMemberIndex {
    private class Members(val type:Class<*>) {
        val publicMethods:List<Method> by lazy { type.methods.toList() }
        val declaredMethods:List<Method> by lazy { type.declaredMethods.toList() }
        val fields:List<Field> by lazy { type.declaredFields.toList() }
        val ancestry:Set<String> by lazy {
            generateSequence<Class<*>>(type) { it.superclass }.map { it.name }.toSet()
        }
        private val publicFields=HashMap<String,Field?>()
        @Synchronized fun publicField(name:String):Field? {
            if(publicFields.containsKey(name))return publicFields[name]
            return runCatching { type.getField(name) }.getOrNull().also {
                if(publicFields.size<64)publicFields[name]=it
            }
        }
    }
    private val classes=object:LinkedHashMap<Class<*>,Members>(64,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Members>)=size>192
    }
    @Synchronized private fun members(type:Class<*>)=classes.getOrPut(type) { Members(type) }
    fun extendsType(type:Class<*>?,name:String)=type!=null && name in members(type).ancestry
    fun publicMethods(type:Class<*>)=members(type).publicMethods
    fun declaredMethods(type:Class<*>)=members(type).declaredMethods
    fun fields(type:Class<*>)=members(type).fields
    fun publicField(type:Class<*>,name:String)=members(type).publicField(name)
}
