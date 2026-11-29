package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Bounded process-local structural lookup. No guessed member invocation, class
 * initialization or untyped fallback. Cache negative and ambiguous resolutions too. */
internal object ContractResolver {
    private data class Key(val owner:Class<*>,val role:String,val types:List<String>)
    private val cache=object:LinkedHashMap<Key,Any?>(96,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Key,Any?>)=size>384
    }
    @Synchronized private fun resolve(key:Key,find:()->Any?):Any? {
        if(cache.containsKey(key))return cache[key]
        return runCatching(find).getOrNull().also { cache[key]=it }
    }
    fun method(owner:Class<*>,name:String,result:String,vararg params:String):Method? =
        resolve(Key(owner,"public:"+name,listOf(result)+params)) {
            owner.methods.filter { m->m.name==name && m.returnType.name==result &&
                m.parameterTypes.map { it.name }==params.toList() &&
                !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) &&
                !m.isBridge && !m.isSynthetic }.singleOrNull()
        } as? Method
    fun enumAccessor(owner:Class<*>,enum:Class<*>):Method? =
        resolve(Key(owner,"enum-getter",listOf(enum.name))) {
            owner.declaredMethods.filter { m->m.returnType==enum && m.parameterCount==0 &&
                !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) &&
                !m.isSynthetic && !m.isBridge }.singleOrNull()?.apply { isAccessible=true }
        } as? Method
    fun typedField(owner:Class<*>,type:Class<*>):Field? =
        resolve(Key(owner,"typed-field",listOf(type.name))) {
            val candidates=mutableListOf<Field>()
            var cursor:Class<*>?=owner
            repeat(5) {
                val current=cursor ?: return@repeat
                if(current.name.startsWith("android.") || current.name.startsWith("java.") ||
                    current.name.startsWith("androidx.")) { cursor=null;return@repeat }
                candidates+=current.declaredFields.filter { it.type==type && !Modifier.isStatic(it.modifiers) }
                cursor=current.superclass
            }
            candidates.singleOrNull()?.apply { isAccessible=true }
        } as? Field
    fun value(owner:Any?,name:String,result:String):Any? {
        if(owner==null)return null
        return runCatching { method(owner.javaClass,name,result)?.invoke(owner) }.getOrNull()
    }
    fun enumName(owner:Any?,enum:Class<*>):String? {
        if(owner==null || !enum.isEnum)return null
        return runCatching { (enumAccessor(owner.javaClass,enum)?.invoke(owner) as? Enum<*>)?.name }.getOrNull()
    }
}
