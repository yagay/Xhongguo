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
    @Test fun outerListenerEvidenceMustAgreeWithPresenterAndUniqueAdapterRole() {
        val a=SeriesPageRoles.ActivityEvidence("a","yy4.b1")
        val p=SeriesPageRoles.PresenterEvidence("yy4.b1","h","ge5.d","i","m75.c","c","d","b")
        val pause=SeriesPageRoles.DetailPause("fragment.Contract","pause")
        val listener=SeriesPageRoles.ListenerEvidence("yy4.c1","a","yy4.b1","i","m75.c","c","b",pause)
        fun match(vararg evidence:SeriesPageRoles.ListenerEvidence)=
            SeriesPageRoles.join(listOf(a),listOf(p),evidence.toList()).single()

        val exact=match(listener,listener.copy(adapterField="other"))
        assertEquals(SeriesPageRoles.Listener("yy4.c1","a",pause),exact.listener)
        assertEquals(exact,SeriesPageRoles.Match.decode(exact.encode()))
        val pageOnly=match(listener.copy(detailPause=null))
        assertEquals(pageOnly,SeriesPageRoles.Match.decode(pageOnly.encode()))
        assertNull(match(listener,listener.copy(listener="another.Listener")).listener)
        assertNull(match(listener.copy(fragment="other")).listener)
    }
}
