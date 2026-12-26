package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MineShortcutPresentationCopyTest {
    private class Prompt
    private data class Legacy(val a: List<String>, val b: Prompt?)
    private data class Current(val a: List<String>, val b: Prompt?, val c: Boolean, val d: Boolean)

    @Test fun currentPresentationPreservesPromptAndBothFlags() {
        val contract = MineShortcutPresentationCopy(Current::class.java, Prompt::class.java, listOf("a", "b", "c", "d"))
        val source = Current(listOf("福利", "订单", "游戏", "预约"), Prompt(), true, false)
        val entries = listOf("预约")
        val copy = contract.copy(source, entries) as Current
        assertSame(entries, copy.a)
        assertSame(source.b, copy.b)
        assertEquals(source.c, copy.c)
        assertEquals(source.d, copy.d)
        assertEquals(listOf("福利", "订单", "游戏", "预约"), source.a)
    }

    @Test fun bothAuditedModelsPreserveAnEmptyReplacementAndNullPrompt() {
        val entries = emptyList<String>()
        val legacy = MineShortcutPresentationCopy(Legacy::class.java, Prompt::class.java, listOf("a", "b"))
        val current = MineShortcutPresentationCopy(Current::class.java, Prompt::class.java, listOf("a", "b", "c", "d"))
        assertEquals(Legacy(entries, null), legacy.copy(Legacy(listOf("订单"), null), entries))
        assertEquals(Current(entries, null, false, true), current.copy(Current(listOf("订单"), null, false, true), entries))
    }

    @Test fun emptyFilteredPresentationRemovesOrphanPromptButPreservesOriginal() {
        val contract = MineShortcutPresentationCopy(Current::class.java, Prompt::class.java, listOf("a", "b", "c", "d"))
        val prompt = Prompt()
        val source = Current(listOf("游戏"), prompt, true, false)
        val empty = contract.copy(source, emptyList<String>(), dropPrompt=true) as Current
        assertEquals(Current(emptyList(),null,true,false),empty)
        assertSame(prompt,source.b)
        val retained = contract.copy(source,listOf("游戏"),dropPrompt=true) as Current
        assertSame(prompt,retained.b)
    }

    @Test fun captureRolesAcceptRenamedModelsAndRejectTheWrongCallbackOrder() {
        val state = "Landroidx/compose/runtime/State;"
        val f1 = "Lkotlin/jvm/functions/Function1;"
        val f2 = "Lkotlin/jvm/functions/Function2;"
        val args = listOf("Lfixture/RenamedDisplay;", "Lfixture/Context;", "Lkotlinx/coroutines/flow/StateFlow;",
            MineShortcutRoles.UI + "RenamedOwner;", state, state, f1,
            "Lcom/dragon/read/kmp/mine/page/model/MineForegroundTone;", f1, f2, f2,
            "Lkotlin/jvm/functions/Function3;", state, f2, f2, "Lkotlin/jvm/functions/Function0;")
        assertTrue(MineShortcutRoles.captureParameters(args))
        assertFalse(MineShortcutRoles.captureParameters(args.toMutableList().apply { this[11] = f2 }))
        val match = MineShortcutRoles.Match(MineShortcutRoles.UI + "RenamedCapture;", args, "display", "Lfixture/Prompt;",
            listOf("rows", "prompt", "flagOne", "flagTwo"), "Lfixture/Group;", "items", "Lfixture/Single;", "entry",
            "Lfixture/More;", "Lfixture/Item;", "id", "title")
        assertEquals(match, MineShortcutRoles.Match.decode(match.encode()))
        val upstream=match.copy(upstream=MineShortcutRoles.UI+"SharedHeader;",upstreamParameters=listOf("F",args[0],"Z"))
        assertEquals(upstream,MineShortcutRoles.Match.decode(upstream.encode()))
        assertEquals(null,MineShortcutRoles.Match.decode(upstream.copy(upstreamParameters=listOf(args[0],args[0])).encode()))
    }
}
