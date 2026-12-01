package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeHookContractTest {
    class FakeEngine {
        fun play() {}
        fun play(value: Int) = value
        fun getVideoID(): String = "id"
        companion object { @JvmStatic fun staticProbe(): Boolean = true }
    }

    @Test fun exactSignatureRejectsWrongOverloadAndReturnType() {
        val c = NativeHookContract
        val cls = FakeEngine::class.java
        val matched = c.methods(cls, listOf(c.sig("play", "void")))
        assertEquals(1, matched.size)
        assertEquals(0, matched.single().parameterCount)
        assertFalse(c.has(cls, c.sig("getVideoID", "int")))
        assertTrue(c.has(cls, c.sig("getVideoID", "java.lang.String")))
        assertFalse(c.has(cls, c.sig("staticProbe", "boolean")))
        assertTrue(c.has(cls, c.sig("staticProbe", "boolean", static = true)))
    }
    @Test fun profileContainsOnlyTargetIdentity() {
        val names = TargetNames.namesFor(TargetNames.CN_PACKAGE, "7.4.7.67")
        assertTrue(TargetNames.isUniversal(names))
        assertEquals("AUTO-CN-7.4.7.67",names.profileId)
        assertEquals(setOf("profileId","packageName","versionName"),
            TargetNames.Names::class.java.declaredFields.filterNot { it.isSynthetic }.map { it.name }.toSet())
    }
    @Test fun unknownVersionHasNoHistoricalMapping() {
        val names=TargetNames.namesFor(TargetNames.CN_PACKAGE,"99.0.0")
        assertTrue(TargetNames.isUniversal(names))
        assertFalse(TargetNames.isSupported(names.packageName,names.versionName))
    }
}
