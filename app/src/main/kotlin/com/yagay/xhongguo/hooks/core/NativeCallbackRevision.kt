package com.yagay.xhongguo.hooks

/** Reference equality: an equal-valued replacement is still a different
 * playback commit or native request. Delayed native observations cannot
 * change either newer record. */
internal object NativeCallbackRevision {
    fun same(record:Any?,current:Any?,request:Any?,pending:Any?):Boolean =
        record===current && request===pending
}
