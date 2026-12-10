package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class HomeTopTabPolicyTest {
    private val tabs=listOf(HomeTopTabPolicy.Tab(10,"合集",null),HomeTopTabPolicy.Tab(20,"关注",null),
        HomeTopTabPolicy.Tab(30,"真人剧",null),HomeTopTabPolicy.Tab(40,"漫剧",null),HomeTopTabPolicy.Tab(50,"推荐",null))
    @Test fun multipleCategoriesAreRemovedAndIndexRemapped() {
        val p=HomeTopTabPolicy.plan(tabs,2,setOf("player_control_home_real_tab","player_control_home_follow_tab"))!!
        assertEquals(listOf(0,3,4),p.kept);assertEquals(40,p.selectedId);assertEquals(1,p.selectedIndex)
    }
    @Test fun lastPageIsRetainedAndUnknownsPreserved() {
        val p=HomeTopTabPolicy.plan(tabs,2,HomeTopTabPolicy.keys)!!
        assertEquals(listOf(2),p.kept);assertTrue(p.retainedLast);assertFalse("player_control_home_real_tab" in p.removedKeys)
        val unknown=HomeTopTabPolicy.Tab(60,"新频道",null)
        assertEquals(listOf(5),HomeTopTabPolicy.plan(tabs+unknown,0,HomeTopTabPolicy.keys)!!.kept)
    }
    @Test fun nativeEnumWinsOverConflictingDisplayName() {
        assertEquals("player_control_home_real_tab",HomeTopTabPolicy.key(HomeTopTabPolicy.Tab(1,"推荐","real_person_feed")))
    }
    @Test fun matchesRenamedKnownEnum() {
        assertEquals("player_control_home_real_tab",HomeTopTabPolicy.key(HomeTopTabPolicy.Tab(1,"新名称","real_person_feed")))
    }
}
