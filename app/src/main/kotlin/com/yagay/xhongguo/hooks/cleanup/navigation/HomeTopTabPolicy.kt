package com.yagay.xhongguo.hooks

/** A single selection plan for cached, response and pager-commit lists.
 * Stable identity is the native tab type, not a displayed position. */
internal object HomeTopTabPolicy {
    data class Tab(val id:Int,val label:String?,val enumName:String?)
    data class Plan(val kept:List<Int>,val removedKeys:Set<String>,val selectedIndex:Int,val selectedId:Int,
                    val removedIds:Set<Int>,val retainedLast:Boolean,val remainingIds:List<Int>)
    private val labels=mapOf("合集" to "album_tab","关注" to "follow_tab","漫剧" to "comic_tab",
        "真人剧" to "real_tab","推荐" to "recommend_tab")
    private val enums=mapOf("video_episode" to "album_tab","follow" to "follow_tab","follow_feed" to "follow_tab",
        "motion_comic_feed" to "comic_tab","comic_series" to "comic_tab","dynamic_comic" to "comic_tab",
        "real_person_feed" to "real_tab","real_person_series" to "real_tab","video_feed" to "recommend_tab")
    val keys=(labels.values+enums.values).map { "player_control_home_"+it }.toSet()
    fun key(tab:Tab):String?=(labels[tab.label?.trim()] ?: enums[tab.enumName])?.let { "player_control_home_"+it }
    fun plan(tabs:List<Tab>,selected:Int,hidden:Set<String>):Plan? {
        if(tabs.size !in 1..100 || tabs.map { it.id }.distinct().size!=tabs.size)return null
        val requested=tabs.indices.filter { key(tabs[it]) in hidden }
        if(requested.isEmpty())return null
        val original=selected.coerceIn(0,tabs.lastIndex)
        val remaining=tabs.indices.filterNot { it in requested }
        val retainedLast=remaining.isEmpty()
        // A pager may never have zero pages; retain the current page if every
        // category is selected for removal. Do not report that page as hidden.
        val kept=remaining.ifEmpty { listOf(original) }
        val removed=requested.filterNot { it in kept }
        val target=original.takeIf { it in kept } ?: kept.minWithOrNull(compareBy<Int> { kotlin.math.abs(it-original) }.thenBy { it })!!
        return Plan(kept,removed.mapNotNull { key(tabs[it]) }.toSet(),kept.indexOf(target),tabs[target].id,
            removed.map { tabs[it].id }.toSet(),retainedLast,kept.map { tabs[it].id })
    }
}
