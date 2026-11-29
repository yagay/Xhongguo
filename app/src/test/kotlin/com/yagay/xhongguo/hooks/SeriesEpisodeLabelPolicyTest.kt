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
}
