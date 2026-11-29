package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class PresentationTicketsTest {
    @Test fun latestTransferInvalidatesOldVerificationForExactEngine() {
        val first=Any();val second=Any()
        val tickets=PresentationTickets()
        val old=tickets.advance(first)
        val other=tickets.advance(second)
        assertEquals(old,tickets.ticket(first))
        val updated=tickets.advance(first)
        assertNotEquals(old,updated)
        assertEquals(updated,tickets.ticket(first))
        assertEquals(other,tickets.ticket(second))
    }
    @Test fun equalObjectsStillHaveIndependentTickets() {
        val first=String(charArrayOf('x'));val second=String(charArrayOf('x'))
        val tickets=PresentationTickets()
        val old=tickets.advance(first)
        val next=tickets.advance(second)
        assertEquals(old,tickets.ticket(first))
        assertEquals(next,tickets.ticket(second))
    }
}
