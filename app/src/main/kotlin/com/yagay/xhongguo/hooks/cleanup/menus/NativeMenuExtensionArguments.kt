package com.yagay.xhongguo.hooks

import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Conservative runtime evidence for newly added reference constructor parameters. */
internal object NativeMenuExtensionArguments {
    data class Contract(
        private val fields: List<Field>,
        val values: List<Any?>,
        val sampleCount: Int,
        val verifiedExternalDefault: Boolean
    ) {
        fun verify(candidate: Any) {
            require(fields.indices.all { fields[it].get(candidate) === values[it] }) {
                "Native menu extension field round-trip failed"
            }
        }
    }

    fun resolve(itemType: Class<*>, extraTypes: List<Class<*>>, hostItems: List<*>,
                verifiedNullType: Class<*>? = null, isInjected: (Any) -> Boolean): Contract {
        val samples = hostItems.filterNotNull().filter { it.javaClass == itemType && !isInjected(it) }
        require(samples.isNotEmpty()) { "No unfiltered native menu samples" }
        require(extraTypes.distinct().size == extraTypes.size) { "Repeated extension parameter type" }
        val fields = extraTypes.map { type ->
            require(!type.isPrimitive) { "Primitive extension parameter: ${type.name}" }
            val candidates = itemType.declaredFields.filter {
                !Modifier.isStatic(it.modifiers) && it.type == type
            }
            require(candidates.size == 1) {
                "Ambiguous extension field: ${type.name} fields=${candidates.size}"
            }
            candidates.single().apply { isAccessible = true }
        }
        val verifiedDefault = verifiedNullType != null && extraTypes == listOf(verifiedNullType)
        require(verifiedNullType == null || verifiedDefault) { "Native menu default no longer matches constructor tail" }
        val values = fields.map { field ->
            if (verifiedDefault) return@map null
            val value = field.get(samples.first())
            // Null is accepted only when every real host item has null here.
            // Non-null references must be the same enum singleton; never reuse opaque item state.
            require((value == null || field.type.isEnum) && samples.all { field.get(it) === value }) {
                "No consistent safe extension value: ${field.type.name} samples=${samples.size}"
            }
            value
        }
        return Contract(fields, values, samples.size, verifiedDefault)
    }
}
