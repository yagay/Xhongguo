package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test

class TextReplacementTest {
    @Test fun independentEditsUseOriginalCoordinates() {
        val a=TextReplacement(0..1,"第3集")
        val b=TextReplacement(5..8,"")
        assertEquals(listOf(b,a),TextReplacement.combine(10,listOf(a,b)))
    }
    @Test fun hidingOverlappingLabelWinsAndInvalidRangesAreIgnored() {
        val a=TextReplacement(0..1,"第3集")
        val b=TextReplacement(0..4,"")
        assertEquals(listOf(b),TextReplacement.combine(5,listOf(a,b,TextReplacement(8..9,"x"))))
    }
}
