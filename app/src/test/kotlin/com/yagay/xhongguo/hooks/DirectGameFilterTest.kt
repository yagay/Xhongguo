package com.dragon.read.component.biz.impl.bookmall.model

import com.yagay.xhongguo.AdCleanupPolicy.Category
import com.yagay.xhongguo.hooks.FeedRules
import com.yagay.xhongguo.hooks.LiveFeedPolicy
import org.junit.Assert.*
import org.junit.Test

private class DirectGameSingleColumnCellModel(val sourceCellId:Long,val parseSuccess:Any)

class DirectGameFilterTest {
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
