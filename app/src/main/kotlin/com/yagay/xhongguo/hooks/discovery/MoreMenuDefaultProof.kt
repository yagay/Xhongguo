package com.yagay.xhongguo.hooks

internal object MoreMenuDefaultProof {
    /** A literal zero or an object-register move in a straight-line suffix. */
    data class Write(val at: Int, val destination: Int, val source: Int? = null)

    fun zeroOrigin(writes: List<Write>, register: Int): Int? {
        var wanted = register
        for (write in writes.asReversed()) {
            if (write.destination == wanted) wanted = write.source ?: return write.at
        }
        return null
    }

    fun uninterrupted(origin: Int, invoke: Int, targets: Set<Int>): Boolean =
        targets.none { it > origin && it <= invoke }
}
