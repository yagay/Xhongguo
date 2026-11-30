package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeObserverPipelineTest {
    @Test fun nativeRunsOnceAndPublishesInReverseOrder() {
        val events=mutableListOf<String>()
        val observers=listOf<Pair<String,(Unit)->(() -> Unit)?>>(
            "a" to { events.add("capture-a"); { events.add("publish-a"); Unit } },
            "bad" to { error("observer") },
            "b" to { events.add("capture-b"); { events.add("publish-b"); Unit } }
        )
        val result=NativeObserverPipeline.invoke(observers,Unit,
            { _,work->runCatching(work).getOrNull() },{ _,work->runCatching(work) },
            { events.add("native"); 42 })
        assertEquals(42,result)
        assertEquals(listOf("capture-a","capture-b","native","publish-b","publish-a"),events)
    }
    @Test fun failedNativeCallDoesNotPublish() {
        var published=false
        val observers=listOf<Pair<String,(Unit)->(() -> Unit)?>>("a" to { { published=true } })
        val failure=runCatching { NativeObserverPipeline.invoke(observers,Unit,
            { _,work->work() },{ _,work->work() },{ error("native") }) }
        assertTrue(failure.isFailure)
        assertFalse(published)
    }
    @Test fun observersSeeExactNativeResultAndCannotReplayCall() {
        val seen=mutableListOf<Any?>()
        val result=Any()
        var calls=0
        val observers=listOf<Pair<String,(Unit)->((Any?)->Unit)?>>(
            "first" to { { value->seen.add(value);Unit } },
            "bad" to { { _->error("publish") } },
            "last" to { { value->seen.add(value);Unit } }
        )
        assertSame(result,NativeObserverPipeline.invokeResult(observers,Unit,
            { _,work->work() },{ _,work->runCatching(work) },{ calls++;result }))
        assertEquals(1,calls)
        assertEquals(listOf(result,result),seen)
    }
}
