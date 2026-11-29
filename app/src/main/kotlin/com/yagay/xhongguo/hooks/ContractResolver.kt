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
            ClassMemberIndex.publicMethods(owner).filter { m->m.name==name && m.returnType.name==result &&
                m.parameterTypes.map { it.name }==params.toList() &&
                !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) &&
                !m.isBridge && !m.isSynthetic }.singleOrNull()
        } as? Method
    /** Cached exact legacy names; match the original public no-arg lookup order.
     * Typed native contracts continue to use method(), not this compatibility path. */
    fun legacyNoArg(owner:Class<*>,name:String):Method? =
        resolve(Key(owner,"legacy-noarg:"+name,emptyList())) {
            ClassMemberIndex.publicMethods(owner).firstOrNull { it.name==name && it.parameterCount==0 }
        } as? Method
    fun namedField(owner:Class<*>,name:String):Field? =
        resolve(Key(owner,"named-field:"+name,emptyList())) {
            var cursor:Class<*>?=owner
            var found:Field?=null
            while(cursor!=null && cursor!=Any::class.java) {
                val current=cursor
                try { found=current.getDeclaredField(name).apply { isAccessible=true };break }
                catch(_:NoSuchFieldException) { cursor=current.superclass }
            }
            found
        } as? Field
    fun legacyValue(owner:Any?,name:String):Any? =
        if(owner==null)null else runCatching { legacyNoArg(owner.javaClass,name)?.invoke(owner) }.getOrNull()
    fun enumAccessor(owner:Class<*>,enum:Class<*>):Method? =
        resolve(Key(owner,"enum-getter",listOf(enum.name))) {
            ClassMemberIndex.declaredMethods(owner).filter { m->m.returnType==enum && m.parameterCount==0 &&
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
                candidates+=ClassMemberIndex.fields(current).filter { it.type==type && !Modifier.isStatic(it.modifiers) }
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
