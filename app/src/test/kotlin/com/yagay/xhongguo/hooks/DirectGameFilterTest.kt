package com.dragon.read.component.biz.impl.bookmall.model

import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.hooks.FeedRules
import com.yagay.xhongguo.hooks.LiveFeedPolicy
import org.junit.Assert.*
import org.junit.Test

private class DirectGameSingleColumnCellModel(val sourceCellId:Long,val parseSuccess:Any)

class DirectGameFilterTest {
    @Test fun gamesNeverReappearFromEmptyOrPreloadedWindows() {
        val game=DirectGameSingleColumnCellModel(2L,Any())
        val match:(Any?)->Boolean={ FeedRules.reason(it,setOf(Category.MINI_GAME))==Category.MINI_GAME }
        val all=LiveFeedPolicy.withoutGames(listOf(game),listOf(game),1,match)
        assertTrue(all.head.isEmpty() && all.tail.isEmpty())
        assertEquals(0,all.position)
        val mixed=LiveFeedPolicy.withoutGames(listOf(game),listOf(game,"a","b"),3,match)
        assertEquals(listOf("a","b"),mixed.head)
        assertTrue(mixed.tail.isEmpty())
        assertEquals(1,mixed.position)
        assertEquals(-1,LiveFeedPolicy.withoutGames(listOf(game),emptyList(),-1,match).position)
    }
    @Test fun filterOnlyVerifiedCardsAndRemapSelection() {
        val card=DirectGameSingleColumnCellModel(2L,Any())
        val active=setOf(Category.MINI_GAME)
        assertNull(FeedRules.reason(card,setOf(Category.LIVE)))
        assertNull(FeedRules.reason("点击进入游戏",active))
        val source=listOf("a",card,"b")
        val result=LiveFeedPolicy.filter(source,2) { FeedRules.reason(it,active)==Category.MINI_GAME }
        assertEquals(listOf("a","b"),result.items)
        assertEquals(1,result.selectedIndex)
        assertEquals(3,source.size)
    }
}
