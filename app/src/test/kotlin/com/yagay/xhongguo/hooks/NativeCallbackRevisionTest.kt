package com.yagay.xhongguo.hooks

import org.junit.Assert.*
import org.junit.Test

class NativeCallbackRevisionTest {
    private data class EqualValue(val id:Int)
    @Test fun replacedRecordOrRequestRejectsOldCallback() {
        val record=EqualValue(1)
        val request=EqualValue(2)
        assertTrue(NativeCallbackRevision.same(record,record,request,request))
        assertFalse(NativeCallbackRevision.same(record,EqualValue(1),request,request))
        assertFalse(NativeCallbackRevision.same(record,record,request,EqualValue(2)))
        assertFalse(NativeCallbackRevision.same(record,null,request,request))
        assertTrue(NativeCallbackRevision.same(null,null,null,null))
    }
}
