package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Bounded process-local structural lookup. No guessed member invocation, class
 * initialization or untyped fallback. Cache negative and ambiguous resolutions too. */
internal object ContractResolver {
    private data class Key(val owner:Class<*>,val role:String,val types:List<Any>)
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
    // Nearest-class-first fallback for explicit compatibility member names.
    // Cache only member metadata, never instance values or invocation failures.
    private fun legacyMembers(owner:Class<*>,name:String,methods:Boolean):List<Any> {
        @Suppress("UNCHECKED_CAST")
        return resolve(Key(owner,if(methods)"legacy-declared:"+name else "legacy-fields:"+name,emptyList())) {
            val result=ArrayList<Any>()
            var cursor:Class<*>?=owner
            while(cursor!=null) {
                val type=cursor
                runCatching {
                    val member=if(methods)ClassMemberIndex.declaredMethods(type).firstOrNull {
                        it.name==name && it.parameterCount==0
                    } else type.getDeclaredField(name)
                    member?.let { result.add(it) }
                }
                cursor=type.superclass
            }
            result
        } as? List<Any> ?: emptyList()
    }
    fun legacyReadField(instance:Any,name:String):Any? {
        for(member in legacyMembers(instance.javaClass,name,false))try {
            return (member as Field).apply { isAccessible=true }.get(instance)
        } catch(_:Throwable) {}
        return null
    }
    fun legacyWriteField(instance:Any,name:String,value:Any?):Boolean {
        for(member in legacyMembers(instance.javaClass,name,false))try {
            (member as Field).apply { isAccessible=true }.set(instance,value)
            return true
        } catch(_:Throwable) {}
        return false
    }
    fun legacyInvokeDeclared(instance:Any,name:String):Any? {
        for(member in legacyMembers(instance.javaClass,name,true))try {
            return (member as Method).apply { isAccessible=true }.invoke(instance)
        } catch(_:Throwable) {}
        return null
    }
    fun legacyValue(owner:Any?,name:String):Any? =
        if(owner==null)null else runCatching { legacyNoArg(owner.javaClass,name)?.invoke(owner) }.getOrNull()
    /** Explicit legacy name/signature, preserving nearest-class lookup. */
    fun legacyDeclared(owner:Class<*>,name:String,vararg args:Class<*>):Method? =
        resolve(Key(owner,"legacy-exact:"+name,args.toList())) {
            if(name.isBlank())return@resolve null
            var type:Class<*>?=owner
            var result:Method?=null
            while(type!=null) {
                val t=type
                result=runCatching { t.getDeclaredMethod(name,*args).apply { isAccessible=true } }.getOrNull()
                if(result!=null)break
                type=t.superclass
            }
            result
        } as? Method
    fun verifiedDeclared(owner:Class<*>,name:String,result:Class<*>,args:Array<out Class<*>>,dispatch:Boolean):Method? =
        resolve(Key(owner,if(dispatch)"interface-dispatch:"+name else "concrete-hook:"+name,listOf(result)+args)) {
            val m=owner.getDeclaredMethod(name,*args)
            require(m.returnType==result && !Modifier.isStatic(m.modifiers) && !m.isBridge && !m.isSynthetic)
            if(dispatch)require(owner.isInterface && Modifier.isPublic(m.modifiers))
            else require(!Modifier.isAbstract(m.modifiers))
            m.apply { isAccessible=true }
        } as? Method
    /** Explicit static role; never relax the instance/interface validators. */
    fun verifiedStatic(owner:Class<*>,name:String,result:Class<*>,args:Array<out Class<*>>):Method? =
        resolve(Key(owner,"static-hook:"+name,listOf(result)+args)) {
            val m=owner.getDeclaredMethod(name,*args)
            require(m.returnType==result && Modifier.isStatic(m.modifiers) &&
                !Modifier.isAbstract(m.modifiers) && !m.isBridge && !m.isSynthetic)
            m.apply { isAccessible=true }
        } as? Method
    /** Nearest concrete implementation, with exact signature and no guessed overload. */
    fun concreteInHierarchy(owner:Class<*>,name:String,result:Class<*>,vararg args:Class<*>):Method? =
        resolve(Key(owner,"hierarchy-concrete:"+name,listOf(result)+args)) {
            generateSequence<Class<*>>(owner) { it.superclass }.mapNotNull { type->
                ClassMemberIndex.declaredMethods(type).filter { m->
                    m.name==name && m.returnType==result && m.parameterTypes.toList()==args.toList() &&
                        !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) &&
                        !m.isSynthetic && !m.isBridge
                }.singleOrNull()
            }.firstOrNull()?.apply { isAccessible=true }
        } as? Method
    /** Unique shape only; caller must supply independent business evidence. */
    fun uniqueShape(owner:Class<*>,result:Class<*>,vararg args:Class<*>):Method? =
        resolve(Key(owner,"unique-concrete-shape",listOf(result)+args)) {
            ClassMemberIndex.declaredMethods(owner).filter { m->
                m.returnType==result && m.parameterTypes.toList()==args.toList() &&
                    !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) &&
                    !m.isSynthetic && !m.isBridge
            }.singleOrNull()?.apply { isAccessible=true }
        } as? Method
    fun enumAccessor(owner:Class<*>,enum:Class<*>):Method? =
        resolve(Key(owner,"enum-getter",listOf(enum))) {
            ClassMemberIndex.declaredMethods(owner).filter { m->m.returnType==enum && m.parameterCount==0 &&
                !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) &&
                !m.isSynthetic && !m.isBridge }.singleOrNull()?.apply { isAccessible=true }
        } as? Method
    fun typedField(owner:Class<*>,type:Class<*>):Field? =
        resolve(Key(owner,"typed-field",listOf(type))) {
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
