package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.AdCleanupPolicy.Category

internal object FeedRules {
    val categories=listOf(Category.LIVE,Category.MINI_GAME,Category.PUGC,Category.TYPES,Category.TAGS)
    private data class Selection(val types:Set<String>,val tags:Set<String>)
    @Volatile private var selected=Selection(emptySet(),emptySet())
    fun configure(prefs:RuntimeSettingsValues) {
        fun values(prefix:String)=prefs.keys.asSequence().filter {
            it.startsWith(prefix) && AdCleanupPolicy.isRule(it) && prefs.getBoolean(it,false)
        }.take(40).map { it.removePrefix(prefix) }.toSet()
        selected=Selection(values(AdCleanupPolicy.TYPE_PREFIX),values(AdCleanupPolicy.TAG_PREFIX))
    }
    private val models=setOf("VideoMiniGameModel","VideoTabSingleMiniGameModel")
        .map { "com.dragon.read.feed.bookmall.subtab.model."+it }.toSet()
    private val games=java.util.concurrent.ConcurrentHashMap<Class<*>,Boolean>()
    private fun game(item:Any)=games.getOrPut(item.javaClass) {
        generateSequence<Class<*>>(item.javaClass) { it.superclass }.any { type ->
            type.name in models && listOf("lynxData","lynxUrl").all {
                val field=type.getDeclaredField(it)
                field.type==String::class.java && !java.lang.reflect.Modifier.isStatic(field.modifiers)
            }
        }
    }
    fun reason(item:Any?,active:Set<Category>):Category? {
        if(item==null)return null
        val rules=selected
        return when {
            Category.MINI_GAME in active && game(item)->Category.MINI_GAME
            Category.PUGC in active && PugcFilterPolicy.isPugcModel(item)->Category.PUGC
            Category.TYPES in active && rules.types.isNotEmpty() &&
                FeedVideoTypePolicy.isBlocked(FeedTagRegistry.videoType(item)?.key,rules.types)->Category.TYPES
            Category.TAGS in active && rules.tags.isNotEmpty() &&
                FeedTagPolicy.isBlocked(FeedTagRegistry.tagsFor(item),rules.tags)->Category.TAGS
            else->null
        }
    }
}
