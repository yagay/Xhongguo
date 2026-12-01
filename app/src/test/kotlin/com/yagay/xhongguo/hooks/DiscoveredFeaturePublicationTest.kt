package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoveredFeaturePublicationTest {
    @Test fun failureDoesNotDropLaterFeaturesOrMaskRetry() {
        val calls=mutableListOf<String>()
        val batch=DiscoveredFeaturePublication { route,_ -> calls.add(route);error("diagnostic failure") }
        batch.port("first") { error("binding failure") }
        batch.port("second") { calls.add("second") }
        assertEquals(listOf("first","second"),calls)
        assertTrue(runCatching { batch.finish() }.isFailure)
    }
    @Test fun completedPublicationDoesNotRequestRetry() {
        val batch=DiscoveredFeaturePublication { _,_->error("unexpected") }
        batch.port("first") { Unit }
        batch.finish()
    }
}
