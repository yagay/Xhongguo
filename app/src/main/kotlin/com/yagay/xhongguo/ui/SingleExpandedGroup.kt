package com.yagay.xhongguo.ui

/** One open group per surface; navigation owners decide when to restore it. */
internal class SingleExpandedGroup {
    var group:String?=null
        private set
    fun restore(value:String?) { group=value }
    fun toggle(value:String) { group=if(group==value)null else value }
}
