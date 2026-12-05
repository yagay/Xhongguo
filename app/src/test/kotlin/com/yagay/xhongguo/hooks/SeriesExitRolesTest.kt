package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
class SeriesExitRolesTest {
    @Test fun joinsOnlyMatchingManagerFieldsAndUniqueActivityGetter() {
        val manager=SeriesExitRoles.Manager("Luc5/e;","a","d","j","n","Lsc5/f;")
        val ctx=SeriesExitRoles.Context("b","Lsf5/r;","Lsf5/b;","e","Lqv4/x;","Lof5/a;","d")
        val t=SeriesExitRoles.Transfer(manager,"E3","f","e","setRadioMode","Z","ti","Z","Ji","zi","Di",ctx,"i")
        val evidence=SeriesExitRoles.ManagerEvidence(manager.owner,manager.wrapper,manager.model,manager.queue,manager.player,"A0","i")
        val match=SeriesExitRoles.join(listOf(t),listOf(evidence),listOf("e4")).single()
        assertEquals(match,SeriesExitRoles.Match.decode(match.encode()))
        assertTrue(SeriesExitRoles.join(listOf(t),listOf(evidence.copy(queue="wrong")),listOf("e4")).isEmpty())
        assertTrue(SeriesExitRoles.join(listOf(t),listOf(evidence.copy(position="m")),listOf("e4")).isEmpty())
        assertEquals(match,SeriesExitRoles.join(listOf(t,t.copy(position="m")),listOf(evidence),listOf("e4")).single())
        assertTrue(SeriesExitRoles.join(listOf(t),listOf(evidence),listOf("e4","other")).isEmpty())
        assertNull(SeriesExitRoles.join(listOf(t),listOf(evidence,evidence.copy(previous="other")),listOf("e4")).singleOrNull())
    }
}
