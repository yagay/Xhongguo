package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SeriesPageRolesTest {
    @Test fun independentDexRolesJoinOnlyByExactPresenter() {
        val a=SeriesPageRoles.ActivityEvidence("a","yy4.b1")
        val p=SeriesPageRoles.PresenterEvidence("yy4.b1","h","ge5.d","i","m75.c","c","d","b")
        val match=SeriesPageRoles.join(listOf(a),listOf(p)).single()
        assertEquals("c",match.key)
        assertEquals(match,SeriesPageRoles.Match.decode(match.encode()))
        assertTrue(SeriesPageRoles.join(listOf(a),emptyList()).isEmpty())
        assertTrue(SeriesPageRoles.join(listOf(a),listOf(p.copy(presenter="nt4.a1"))).isEmpty())
        assertNull(SeriesPageRoles.join(listOf(a),listOf(p,p.copy(key="another"))).singleOrNull())
        assertNull(SeriesPageRoles.Match.decode(match.copy(adapterField="h").encode()))
    }
}
