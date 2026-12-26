package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType

/** Resolve the existing native episode/candidate graph by types, not field
 * names or positions. Only mutate the submission argument, never native state. */
internal object DownloadSelectionLayout {
    private fun fields(type:Class<*>)=ClassMemberIndex.fields(type).filterNot {
        Modifier.isStatic(it.modifiers) || it.isSynthetic
    }
    private fun listElement(field:Field):Class<*>? {
        if(field.type!=List::class.java)return null
        return (field.genericType as? ParameterizedType)?.actualTypeArguments?.singleOrNull() as? Class<*>
    }
    data class Binding(val getter:Method,val rows:Field,val row:Class<*>,val group:Field,val candidates:Field) {
        fun groups(owner:Any,candidate:Class<*>):List<List<Any>>? {
            val state=getter.invoke(owner) ?:return null
            val items=rows.get(state) as? List<*> ?:return null
            if(items.size>5000 || items.any { it==null || it.javaClass!=row })return null
            val groups=ArrayList<List<Any>>()
            for(item in items.filterNotNull()) {
                val nativeGroup=group.get(item) ?:continue
                val values=candidates.get(nativeGroup) as? List<*> ?:continue
                if(values.size>64 || values.any { it==null || it.javaClass!=candidate })continue
                groups.add(values.filterNotNull())
            }
            return groups
        }
    }
    fun resolve(vm:Class<*>):Binding?=runCatching {
        val pkg=vm.name.substringBeforeLast('.')+"."
        ClassMemberIndex.declaredMethods(vm).filter { m->
            m.parameterCount==0 && m.returnType.name.startsWith(pkg) &&
                !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) && !m.isSynthetic && !m.isBridge
        }.flatMap { getter->
            fields(getter.returnType).mapNotNull rows@{ rows->
                val row=listElement(rows) ?:return@rows null
                if(!row.name.startsWith(pkg))return@rows null
                val matches=fields(row).mapNotNull group@{ group->
                    val type=group.type
                    if(type.isPrimitive || type.name.startsWith("java."))return@group null
                    if(type.declaredConstructors.none { it.parameterTypes.toList()==listOf(String::class.java,List::class.java) })return@group null
                    val list=fields(type).filter { it.type==List::class.java }.singleOrNull() ?:return@group null
                    Binding(getter,rows,row,group,list)
                }
                matches.singleOrNull()
            }
        }.singleOrNull()?.apply {
            getter.isAccessible=true;rows.isAccessible=true;group.isAccessible=true;candidates.isAccessible=true
        }
    }.getOrNull()

    fun labelReader(candidate:Class<*>):((Any)->String?)?=runCatching {
        val source=candidate.declaredConstructors.mapNotNull { ctor->
            val types=ctor.parameterTypes
            types.firstOrNull()?.takeIf { types.size==2 && types[1]==java.lang.Long.TYPE && !it.isPrimitive }
        }.distinct().singleOrNull() ?:return@runCatching null
        val sourceField=fields(candidate).singleOrNull { it.type==source } ?:return@runCatching null
        val quality=fields(source).singleOrNull { it.type==String::class.java } ?:return@runCatching null
        val payload=fields(source).singleOrNull { it.type!=String::class.java && it.type!=Map::class.java }
            ?:return@runCatching null
        source.getDeclaredConstructor(payload.type,String::class.java,Map::class.java)
        sourceField.isAccessible=true;quality.isAccessible=true
        val read:(Any)->String?={ value->sourceField.get(value)?.let { quality.get(it) as? String } }
        read
    }.getOrNull()
}
