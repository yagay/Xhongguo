package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.hooks.NativeEpisodeQueue.Group
import com.yagay.xhongguo.hooks.NativeEpisodeQueue.Item
import com.yagay.xhongguo.hooks.NativeEpisodeQueue.Kind
import com.yagay.xhongguo.hooks.NativeEpisodeQueue.Neighbor
import org.junit.Assert.*
import org.junit.Test

class NativeEpisodeQueueTest {
    private val album=Group(Kind.ALBUM,"42")
    private val series=Group(Kind.SERIES,"42")
    private fun neighbors(index:Int,direction:Int,current:Item,rows:List<Item?>,unknown:Int=-1)=
        NativeEpisodeQueue.adjacent(index,rows.size,direction,current,
            { rows[it]!=null || it==unknown },rows::get)

    @Test fun bothCollectionsUseTheRealAdapterPositionsPastNonVideoRows() {
        for(group in listOf(album,series)) {
            val current=Item("now",group)
            val rows=listOf(Item("prev",group),null,current,null,Item("next",group))
            assertEquals(Neighbor(0,"prev"),neighbors(2,-1,current,rows))
            assertEquals(Neighbor(4,"next"),neighbors(2,1,current,rows))
        }
    }

    @Test fun albumAndSeriesWithEqualTextualIdsRemainSeparate() {
        val current=Item("now",album)
        val rows=listOf(current,Item("other",series),Item("later",album))
        assertNotEquals(album.key,series.key)
        assertNull(neighbors(0,1,current,rows))
        assertNull(neighbors(0,-1,current,rows))
    }

    @Test fun unreadableVideoAndDuplicateCurrentIdDoNotEnableSkip() {
        val current=Item("now",album)
        assertNull(neighbors(0,1,current,listOf(current,null,Item("next",album)),unknown=1))
        assertNull(neighbors(0,1,current,listOf(current,current,Item("next",album))))
    }

    @Test fun discoveryCacheRequiresPagerAdapterListLookupAndRowInterface() {
        val match=NativeEpisodeQueue.Match("pager","Adapter","Parent","rows","Child","lookup","Row")
        assertEquals(match,NativeEpisodeQueue.Match.decode(match.encode()))
        assertNull(NativeEpisodeQueue.Match.decode("pager|Adapter|Parent|rows|Child|lookup"))
    }
}
