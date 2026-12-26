package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeMenuExtensionArgumentsTest {
    private class Payload
    private enum class Slot { A, B }
    private class Item(val id: String, val extension: Payload?, val slot: Slot?)
    private class Duplicate(val first: Payload?, val second: Payload?)

    private fun resolve(groups: List<List<Item>>) = NativeMenuExtensionArguments.resolve(
        Item::class.java, listOf(Payload::class.java, Slot::class.java), groups.flatten()
    ) { (it as Item).id == "settings" || it.id == "reveal" }

    @Test fun samplesSurviveEmptyDestinationAndFiltering() {
        val source = listOf(listOf(Item("native-a", null, Slot.A), Item("native-b", null, Slot.A)),
            emptyList(), emptyList(), emptyList(), emptyList())
        val contract = resolve(source)
        assertEquals(2, contract.sampleCount)
        assertEquals(listOf(null, Slot.A), contract.values)
        contract.verify(Item("settings", null, Slot.A))
        assertTrue(source[3].isEmpty())
    }

    @Test fun excludesBothInjectedItems() {
        val contract = resolve(listOf(listOf(Item("settings", Payload(), Slot.B),
            Item("reveal", Payload(), Slot.B), Item("native", null, Slot.A))))
        assertEquals(1, contract.sampleCount)
        assertEquals(listOf(null, Slot.A), contract.values)
    }

    @Test fun rejectsMissingMixedAndOpaqueEvidence() {
        val payload = Payload()
        listOf(
            emptyList(),
            listOf(Item("settings", null, Slot.A)),
            listOf(Item("native-a", payload, Slot.A), Item("native-b", payload, Slot.A)),
            listOf(Item("native-a", null, Slot.A), Item("native-b", payload, Slot.A)),
            listOf(Item("native-a", null, Slot.A), Item("native-b", null, Slot.B))
        ).forEach { samples ->
            assertTrue(runCatching { resolve(listOf(samples)) }.isFailure)
        }
    }

    @Test fun usesProvenExternalDefaultWithoutCopyingNativeBadges() {
        val samples = listOf(Item("plain", null, null), Item("badged", Payload(), null))
        val contract = NativeMenuExtensionArguments.resolve(Item::class.java,
            listOf(Payload::class.java), samples, Payload::class.java) { false }
        assertTrue(contract.verifiedExternalDefault)
        assertEquals(listOf(null), contract.values)
        contract.verify(Item("settings", null, null))
        assertTrue(runCatching { contract.verify(Item("settings", Payload(), null)) }.isFailure)
        assertTrue(runCatching { NativeMenuExtensionArguments.resolve(Item::class.java,
            listOf(Slot::class.java), samples, Payload::class.java) { false } }.isFailure)
    }

    @Test fun rejectsAmbiguousFieldsAndInvalidRoundTrip() {
        assertTrue(runCatching {
            NativeMenuExtensionArguments.resolve(Duplicate::class.java, listOf(Payload::class.java),
                listOf(Duplicate(null, null))) { false }
        }.isFailure)
        val contract = resolve(listOf(listOf(Item("native", null, Slot.A))))
        assertTrue(runCatching { contract.verify(Item("settings", null, Slot.B)) }.isFailure)
    }
}
