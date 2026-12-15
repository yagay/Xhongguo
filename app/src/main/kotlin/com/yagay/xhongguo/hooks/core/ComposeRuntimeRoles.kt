package com.yagay.xhongguo.hooks

import java.lang.reflect.Modifier

/** Compose interface names are not an ABI of the host APK. Verify the
 * actual capture/field type and erased accessors rather than its class name. */
internal object ComposeRuntimeRoles {
    private const val PREFIX="androidx.compose.runtime."
    fun runtimeDescriptor(value:String)=value.startsWith("Landroidx/compose/runtime/") && value.endsWith(";")
    fun readableState(type:Class<*>):Boolean = runCatching {
        type.name.startsWith(PREFIX) &&
            type.getMethod("getValue").let { it.returnType==Any::class.java && !Modifier.isStatic(it.modifiers) }
    }.getOrDefault(false)
    fun mutableState(type:Class<*>):Boolean = readableState(type) && runCatching {
        type.getMethod("setValue",Any::class.java).let { it.returnType==Void.TYPE && !Modifier.isStatic(it.modifiers) }
    }.getOrDefault(false)

    /** The actual content method on the stable native catalogue view defines
     * the Composer role, including when the runtime interface is obfuscated. */
    fun composer(loader:ClassLoader):Class<*> {
        val owner=Class.forName("com.dragon.read.component.shortvideo.impl.catalogview.KmpShortSeriesCatalogView",false,loader)
        return owner.declaredMethods.filter { m->
            val p=m.parameterTypes
            !Modifier.isStatic(m.modifiers) && !Modifier.isAbstract(m.modifiers) &&
                !m.isSynthetic && !m.isBridge && m.returnType==Void.TYPE &&
                p.size==2 && p[1]==Integer.TYPE && p[0].isInterface &&
                p[0].name.startsWith(PREFIX) && p[0].methods.count { Modifier.isAbstract(it.modifiers) }>=12
        }.map { it.parameterTypes[0] }.distinct().single()
    }
}
