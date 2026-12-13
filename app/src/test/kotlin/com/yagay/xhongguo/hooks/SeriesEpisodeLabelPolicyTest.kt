package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class SeriesEpisodeLabelPolicyTest {
    @Test fun preservesStatusAndCount() {
        assertEquals("第12集 · 已完结 · 全73集",SeriesEpisodeLabelPolicy.replace("选集 · 已完结 · 全73集",12))
        assertEquals("第3集",SeriesEpisodeLabelPolicy.replace("选集",3))
        assertEquals(" 第9集 连载中 全20集",SeriesEpisodeLabelPolicy.replace(" 选集 连载中 全20集",9))
    }
    @Test fun requiresActualCurrentEpisode() {
        assertEquals(12,SeriesEpisodeLabelPolicy.current("第12集 · 全73集","选集 · 已完结 · 全73集"))
        assertNull(SeriesEpisodeLabelPolicy.current("全73集","选集 · 已完结 · 全73集"))
        assertNull(SeriesEpisodeLabelPolicy.current("第74集","选集 · 已完结 · 全73集"))
        assertNull(SeriesEpisodeLabelPolicy.replace("选集设置",1))
    }
    @Test fun nativeCatalogueBoundEpisodeWithoutEngineVid() {
        assertEquals(17,SeriesEpisodeLabelPolicy.nativeSeriesNumber(17L,"series-A","series-A",null,118L,118L))
        assertEquals(4,SeriesEpisodeLabelPolicy.nativeSeriesNumber(4L,"series-A",null,"series-A",0L,10L))
        assertNull(SeriesEpisodeLabelPolicy.nativeSeriesNumber(4L,"series-A","series-B",null,118L,118L))
        assertNull(SeriesEpisodeLabelPolicy.nativeSeriesNumber(119L,"series-A","series-A",null,118L,118L))
        assertNull(SeriesEpisodeLabelPolicy.nativeSeriesNumber(0L,"series-A","series-A",null,118L,118L))
        assertEquals("第17集 · 已完结 · 全118集",SeriesEpisodeLabelPolicy.replace("选集 · 已完结 · 全118集",17))
    }
    @Test fun nativeTitleLeasePreservesLaterHostUpdate() {
        assertEquals("选集",SeriesEpisodeLabelPolicy.baselineTitle("第12集","选集","第12集"))
        assertEquals("官方新标题",SeriesEpisodeLabelPolicy.baselineTitle("官方新标题","选集","第12集"))
        assertEquals("第13集",SeriesEpisodeLabelPolicy.boundTitle(13,true))
        assertNull(SeriesEpisodeLabelPolicy.boundTitle(13,false))
        assertNull(SeriesEpisodeLabelPolicy.boundTitle(null,true))
    }
}
