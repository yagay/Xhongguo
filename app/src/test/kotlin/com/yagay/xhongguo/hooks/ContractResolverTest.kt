package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class ContractResolverTest {
    enum class Action { ONE,TWO }
    class Unique(private val renamed:Action) { fun arbitrary()=renamed }
    class Ambiguous(private val a:Action,private val b:Action) {
        fun first()=a
        fun second()=b
    }
    class Timeline { fun getDuration():Int=5000;fun getCurrentPlaybackTimeAsync():Int=1200;fun getPlaybackState():Int=1;fun getVideoID():String="vid";fun seekTo(pos:Int){} }
    @Test fun semanticEnumWithoutMemberName() {
        val value=Unique(Action.ONE)
        assertEquals("ONE",ContractResolver.enumName(value,Action::class.java))
        assertEquals(Action.ONE,ContractResolver.typedField(value.javaClass,Action::class.java)?.get(value))
        assertNull(ContractResolver.enumAccessor(Ambiguous::class.java,Action::class.java))
        assertNull(ContractResolver.typedField(Ambiguous::class.java,Action::class.java))
    }
    @Test fun playbackContractMatchesExactSignatures() {
        val value=Timeline()
        assertTrue(PlaybackSdkContract.hasTimeline(value.javaClass))
        assertEquals(5000L,PlaybackSdkContract.duration(value))
        assertEquals(1200L,PlaybackSdkContract.position(value,5000))
        assertEquals(1,PlaybackSdkContract.state(value))
        assertEquals("vid",PlaybackSdkContract.videoId(value))
        assertNotNull(PlaybackSdkContract.seek(value.javaClass))
        assertNull(ContractResolver.method(value.javaClass,"getDuration","long"))
    }
}
