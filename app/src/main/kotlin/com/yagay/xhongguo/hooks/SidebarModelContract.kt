package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Serialized sidebar model, verified by descriptor name/element order and
 * serializer field-read evidence. No serializer is executed at runtime. */
internal object SidebarModelContract {
    const val SERIAL_NAME="com.dragon.read.kmp.mine.model.SidebarFunctionItemModel"
    const val PREFIX="com.dragon.read.kmp.mine.model."
    val elements=listOf("cell_type","cell_name","jump_url","icon","dark_icon","red_dot_id")
    val types=listOf("Ljava/lang/Integer;","Ljava/lang/String;","Ljava/lang/String;",
        "Ljava/lang/String;","Ljava/lang/String;","Ljava/lang/Boolean;")
    data class Match(val owner:String,val fields:List<String>) {
        fun encode()=(listOf(owner)+fields).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val parts=value.split('|')
                if(parts.size!=7 || !parts[0].startsWith(PREFIX) ||
                    parts.drop(1).any { it.isBlank() } || parts.drop(1).distinct().size!=6)return null
                return Match(parts[0],parts.drop(1))
            }
        }
    }
    data class Binding(val model:Class<*>,val id:Field,val title:Field)
    // Keep the small resolved binding alive in the process; the classloader
    // is already retained by the installed target hook.
    private val cache=object:LinkedHashMap<ClassLoader,Binding>(2,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<ClassLoader,Binding>)=size>4
    }
    fun resolve(loader:ClassLoader,match:Match):Binding?=runCatching {
        require(match.owner.startsWith(PREFIX) && match.fields.size==6 && match.fields.distinct().size==6)
        val model=Class.forName(match.owner,false,loader)
        val instance=model.declaredFields.filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
        require(instance.size==6)
        val fields=match.fields.mapIndexed { index,name->
            instance.single { it.name==name && LiveFeedRoutes.descriptor(it.type)==types[index] }
                .apply { isAccessible=true }
        }
        Binding(model,fields[0],fields[1])
    }.getOrNull()
    @Synchronized fun accept(loader:ClassLoader,match:Match):Boolean {
        val value=resolve(loader,match) ?: return false
        cache[loader]=value
        return true
    }
    @Synchronized fun current(loader:ClassLoader)=cache[loader]
    fun auditedFallback(loader:ClassLoader)=resolve(loader,Match(PREFIX+"n",listOf("a","b","c","d","e","f")))
}
