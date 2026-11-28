package com.yagay.xhongguo.hooks

/** Pure list transformation: never mutate host-owned lists or infer live from video metadata. */
internal object LiveFeedPolicy {
    data class Result(val items: List<Any?>, val removed: Int, val selectedIndex: Int?)
    fun filter(items: List<Any?>, selected: Int?, isLive: (Any?) -> Boolean): Result {
        val kept = ArrayList<Any?>(items.size)
        val positions = ArrayList<Int>(items.size)
        for ((index, item) in items.withIndex()) {
            if (!isLive(item)) {
                kept.add(item)
                positions.add(index)
            }
        }
        if (kept.size == items.size) return Result(items, 0, selected)
        val remapped = if (selected == null || positions.isEmpty()) selected else {
            val old = selected.coerceIn(0, items.lastIndex)
            val next = positions.indexOfFirst { it >= old }
            if (next >= 0) next else positions.lastIndex
        }
        return Result(kept, items.size - kept.size, remapped)
    }
}
