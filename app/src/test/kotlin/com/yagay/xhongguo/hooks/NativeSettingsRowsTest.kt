package com.yagay.xhongguo.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeSettingsRowsTest {
    @Test fun nativeRowBindsOnlyToItsListHolder() {
        val builders=NativeSettingsRows.ListRole("settings.Holder",listOf("grouped","plain"))
        val row=NativeSettingsRows.RowRole("settings.Holder","model.Item","model.Action","click")
        val match=NativeSettingsRows.join(listOf(builders),listOf(row,row)).single()
        assertEquals(match,NativeSettingsRows.Match.decode(match.encode()))
        assertTrue(NativeSettingsRows.join(listOf(builders),listOf(row.copy(holder="other.Holder"))).isEmpty())
        assertEquals(2,NativeSettingsRows.join(listOf(builders),listOf(row,row.copy(action="other.Action"))).size)
        assertNull(NativeSettingsRows.Match.decode(match.encode()+"|plain"))
    }
}
