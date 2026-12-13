package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class HomeTopTabPolicyTest {
    private val tabs=listOf(HomeTopTabPolicy.Tab(10,"合集","video_episode"),HomeTopTabPolicy.Tab(20,"关注","follow"),
        HomeTopTabPolicy.Tab(30,"真人剧","real_person_feed"),HomeTopTabPolicy.Tab(40,"漫剧","motion_comic_feed"),HomeTopTabPolicy.Tab(50,"推荐","video_feed"))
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
    @Test fun repeatedNativeFilteringIsIdempotent() {
        val hidden=setOf("player_control_home_comic_tab","player_control_home_album_tab")
        val plan=HomeTopTabPolicy.plan(tabs,0,hidden)!!
        val filtered=plan.kept.map { tabs[it] }
        assertNull(HomeTopTabPolicy.plan(filtered,plan.selectedIndex,hidden))
        assertEquals(listOf(20,30,50),plan.remainingIds)
    }
    @Test fun nativeEnumWinsOverConflictingDisplayName() {
        assertEquals("player_control_home_real_tab",HomeTopTabPolicy.key(HomeTopTabPolicy.Tab(1,"推荐","real_person_feed")))
    }
    @Test fun unknownTypeCannotBeHiddenByDisplayName() {
        assertNull(HomeTopTabPolicy.key(HomeTopTabPolicy.Tab(60,"推荐","unknown_tab_type")))
    }
    @Test fun matchesRenamedKnownEnum() {
        assertEquals("player_control_home_real_tab",HomeTopTabPolicy.key(HomeTopTabPolicy.Tab(1,"新名称","real_person_feed")))
    }
}
