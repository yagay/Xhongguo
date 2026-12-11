package com.yagay.xhongguo.hooks

internal object CommentConfirmationPolicy {
    fun sameVideo(expected:String,actual:String?)=expected.isNotBlank() && expected==actual
    fun inWindow(expectedOrientation:Int,actualOrientation:Int,elapsed:Long)=
        expectedOrientation==actualOrientation && elapsed in 0L..3000L
}
