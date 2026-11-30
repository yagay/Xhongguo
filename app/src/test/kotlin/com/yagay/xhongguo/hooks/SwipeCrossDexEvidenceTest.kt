package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SwipeCrossDexEvidenceTest {
    @Test fun joinsOnlyExactSymbolicSwitchAndPlayer() {
        val reset=SwipeReleaseRoles.Reset("O0","c","LPlayer;","E3","B","P","Q","b")
        val sw=SwipeReleaseRoles.Switch("c","LPlayer;","f","g","prepare.c","b","b")
        assertTrue(SwipeReleaseRoles.join(listOf(reset),emptyList()).isEmpty())
        assertTrue(SwipeReleaseRoles.join(emptyList(),listOf(sw)).isEmpty())
        assertEquals("O0",SwipeReleaseRoles.join(listOf(reset),listOf(sw)).single().reset)
        assertTrue(SwipeReleaseRoles.join(listOf(reset),listOf(sw.copy(player="LOther;"))).isEmpty())
        assertTrue(SwipeReleaseRoles.join(listOf(reset),listOf(sw.copy(switch="d"))).isEmpty())
        assertEquals(2,SwipeReleaseRoles.join(listOf(reset),listOf(sw,sw.copy(next="h"))).size)
    }
}
