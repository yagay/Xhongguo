package com.yagay.xhongguo.hooks

/** Pure list transformation: never mutate host-owned lists or infer live from video metadata. */
internal object LiveFeedPolicy {
    data class Result(val items: List<Any?>, val removed: Int, val selectedIndex: Int?)
    data class GameBatch(val head:List<Any?>,val tail:List<Any?>,val position:Int,val removed:Int)
    fun withoutGames(head:List<Any?>,tail:List<Any?>,position:Int,isGame:(Any?)->Boolean):GameBatch {
        val first=filter(head,null,isGame)
        val rest=filter(tail,null,isGame)
        val removed=first.removed+rest.removed
        if(removed==0)return GameBatch(head,tail,position,0)
        val next=when {
            position<0 -> position
            first.items.isEmpty() && rest.items.isEmpty() -> 0
            else -> filter(head+tail,position,isGame).selectedIndex ?: 0
        }
        return if(first.items.isEmpty())GameBatch(rest.items,emptyList(),next,removed)
            else GameBatch(first.items,rest.items,next,removed)
    }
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
