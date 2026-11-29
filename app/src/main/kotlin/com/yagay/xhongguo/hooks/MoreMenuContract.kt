package com.yagay.xhongguo.hooks

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** The stable Compose capture in 7.3.5.32 and 7.4.2.32 has the same parameter
 * roles despite different obfuscated model/image types. 7.4.7.67 adds an
 * optional trailing MutableState; retain it unchanged. Never bind by version alone. */
internal class MoreMenuContract private constructor(
    val capture:Constructor<*>,val model:Class<*>,val keyType:Class<*>,
    val fields:List<Field>,val metadata:Field,val copy:Constructor<*>,
    val f0:Class<*>,val f1:Class<*>
) {
    fun id(item:Any?)=ContractResolver.enumName(item,keyType)
    fun replacement(original:Any,lists:List<List<*>>):Any? {
        if(original.javaClass!=model || lists.size!=5)return null
        val meta=metadata.get(original)
        val result=copy.newInstance(lists[0],lists[1],lists[2],lists[3],lists[4],meta)
        // A structurally similar model can reorder roles. Never pass it to
        // the native UI unless all fields have the requested exact identities.
        return result.takeIf { value->fields.indices.all { fields[it].get(value)===lists[it] } &&
            metadata.get(value)===meta }
    }
    companion object {
        private const val PREFIX="com.dragon.read.component.shortvideo.ssbiz.panel.more."
        fun resolve(loader:ClassLoader):MoreMenuContract?=runCatching {
            fun load(n:String)=Class.forName(n,false,loader)
            val key=load(PREFIX+"state.MoreItemKey")
            require(key.isEnum)
            val f0=load("kotlin.jvm.functions.Function0")
            val f1=load("kotlin.jvm.functions.Function1")
            val ui=load(PREFIX+"ui.MorePanelScreenKt\$a")
            val ctor=ui.declaredConstructors.single { c->
                val p=c.parameterTypes
                p.size in 13..14 && (p.size==13 || p[13].name=="androidx.compose.runtime.MutableState") &&
                    p[0].name==PREFIX+"state.MorePanelPresentation" &&
                    p[1].name=="androidx.compose.ui.Modifier" && p[2]==Boolean::class.javaPrimitiveType &&
                    !p[3].isPrimitive && p[4]==Long::class.javaPrimitiveType &&
                    p[5]==Boolean::class.javaPrimitiveType && p[6]==Boolean::class.javaPrimitiveType &&
                    p[7]==f0 && p[8]==f1 && p[9]==f1 && p[10]==Long::class.javaPrimitiveType &&
                    p[11].name.startsWith("androidx.compose.ui.graphics.") && p[12]==f1
            }.apply { isAccessible=true }
            val model=ctor.parameterTypes[3]
            val instance=model.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
            require(instance.size==6)
            // Both actual DEX models expose these five ordered fields and one
            // metadata field. The replacement round-trip verifies actual ordering.
            val fields=listOf("a","b","c","d","e").map { n->
                instance.single { it.name==n && it.type==List::class.java }.apply { isAccessible=true }
            }
            val meta=instance.single { it !in fields && !it.type.isPrimitive }.apply { isAccessible=true }
            val copy=model.getDeclaredConstructor(List::class.java,List::class.java,List::class.java,
                List::class.java,List::class.java,meta.type).apply { isAccessible=true }
            MoreMenuContract(ctor,model,key,fields,meta,copy,f0,f1)
        }.getOrNull()
    }
}
