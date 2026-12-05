package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class PlaybackGenerationTest {
    @Test fun onlyConfirmedSameVideoReusesGeneration() {
        val engine=Any()
        assertEquals(4L,ConfirmedVideoIdentity.generation(engine,"a",4L,engine,"a",5L))
        assertEquals(5L,ConfirmedVideoIdentity.generation(engine,"a",4L,engine,"b",5L))
        assertEquals(5L,ConfirmedVideoIdentity.generation(engine,"a",4L,Any(),"a",5L))
        assertEquals(5L,ConfirmedVideoIdentity.generation(engine,null,4L,engine,null,5L))
        assertEquals(5L,ConfirmedVideoIdentity.generation(null,null,null,engine,"a",5L))
    }
}
