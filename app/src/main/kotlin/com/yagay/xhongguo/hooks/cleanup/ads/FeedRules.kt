package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.AdCleanupPolicy.Category

internal object FeedRules {
    val promotions=setOf(Category.MINI_GAME,Category.FEED,Category.RED_PACKET)
    val categories=promotions+listOf(Category.LIVE,Category.PUGC,Category.TYPES,Category.TAGS)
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
    private const val CELL="com.dragon.read.component.biz.impl.bookmall.model.DirectGameSingleColumnCellModel"
    private const val CARD="com.dragon.read.component.shortvideo.api.directgame.singlecolumn.DirectGameSingleColumnModel"
    private fun direct(type:Class<*>):Boolean {
        if(type.name!=CELL && type.name!=CARD)return false
        fun field(name:String)=type.getDeclaredField(name).also {
            require(!java.lang.reflect.Modifier.isStatic(it.modifiers))
        }.type
        if(field("sourceCellId")!=java.lang.Long.TYPE)return false
        val ctor=type.declaredConstructors.singleOrNull {
            !it.isSynthetic && it.parameterCount==2 && it.parameterTypes.first()==java.lang.Long.TYPE &&
                !it.parameterTypes.last().isPrimitive
        } ?: return false
        return if(type.name==CELL)field("parseSuccess")==ctor.parameterTypes.last()
        else !field("directGameCommonModelState").isPrimitive &&
            type.getMethod("getVideoData").returnType.name==NativeHookContract.VIDEO &&
            type.getMethod("getExtraData").returnType==Map::class.java
    }
    private val games=java.util.concurrent.ConcurrentHashMap<Class<*>,Boolean>()
    private fun game(item:Any)=games.getOrPut(item.javaClass) {
        generateSequence<Class<*>>(item.javaClass) { it.superclass }.any { type ->
            direct(type) || type.name in models && listOf("lynxData","lynxUrl").all {
                val field=type.getDeclaredField(it)
                field.type==String::class.java && !java.lang.reflect.Modifier.isStatic(field.modifiers)
            }
        }
    }
    private const val PACKET="com.dragon.read.component.biz.impl.bookmall.holder.video.VideoRedPacketHolder\$VideoRedPacketModel"
    private const val AD="com.dragon.read.component.biz.impl.bookmall.holder.staggeredinfinite.model.AdModel"
    private fun promotion(type:Class<*>):Category? = when(type.name) {
        PACKET -> {
            val task=type.getDeclaredField("ugTaskInfo")
            if(!java.lang.reflect.Modifier.isStatic(task.modifiers) &&
                task.type.name==PACKET.substringBefore('Any?,active:Set<Category>):Category? {
        if(item==null)return null
        promotion(item.javaClass)?.takeIf { it in active }?.let { return it }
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
)+"\$UGTaskInfo" &&
                type.declaredConstructors.count { it.parameterTypes.map { p->p.name }==
                    listOf("com.dragon.read.rpc.model.CellViewData",task.type.name) }==1)Category.RED_PACKET else null
        }
        AD -> if(listOf("activityId","materialId","bannerName","url").all {
            val field=type.getDeclaredField(it)
            !java.lang.reflect.Modifier.isStatic(field.modifiers) && field.type==String::class.java
        })Category.FEED else null
        else -> null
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
