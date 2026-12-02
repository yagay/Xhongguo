package com.yagay.xhongguo

/** Composite presentation, using the original stored keys for upgrade/backup compatibility. */
internal object SettingsConsolidation {
    const val MALL = "disable_shopping_mall"
    val mallAlias = PlayerControlPolicy.Option(PlayerControlPolicy.Scope.HOME,PlayerControlPolicy.Item.MALL_NAV).key
    val timer = VideoMenuPolicy.key("SCHEDULED_STOP")
    val timerAlias = VideoMenuPolicy.key("SCHEDULED_STOP_OPTION")
    val legacy = setOf(SettingsKeys.LEGACY_CLEAR_SCREEN,SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR,SettingsKeys.LEGACY_HIDE_PROGRESS)
    val retired = setOf("ad_block","auto_hide_unsupported","show_unsupported","show_experimental") + TimelinePreferences.retired
    val pairs = PlayerControlPolicy.Scope.entries.flatMap { scope ->
        listOf(PlayerControlPolicy.Item.COLLECT to PlayerControlPolicy.Item.COLLECT_COUNT,
            PlayerControlPolicy.Item.COMMENT to PlayerControlPolicy.Item.COMMENT_COUNT,
            PlayerControlPolicy.Item.LIKE to PlayerControlPolicy.Item.LIKE_COUNT).map { (button,count) ->
            PlayerControlPolicy.Option(scope,button).key to PlayerControlPolicy.Option(scope,count).key
        }
    }.toMap()
    val aliases = pairs.values.toSet()+PlayerControlPolicy.authorAliases+setOf(mallAlias,timerAlias,"default_speed_value","download_limit_values")
    fun primary(key:String) = pairs.entries.firstOrNull { it.value==key }?.key
        ?: PlayerControlPolicy.authorGroups.entries.firstOrNull { key in it.value }?.key ?: when(key) {
        mallAlias -> MALL
        timerAlias -> timer
        "default_speed_value" -> "default_speed"
        "download_limit_values" -> "download_limit_unlimit"
        else -> key
    }
    fun mallDisabled(read:(String)->Boolean) = read(MALL) || (read(PlayerControlPolicy.MASTER) && read(mallAlias))
    fun mode(button:Boolean,count:Boolean) = if(button)2 else if(count)1 else 0
    fun modeValues(key:String,mode:Int):Map<String,Any> = mapOf(key to (mode==2),pairs.getValue(key) to (mode==1))
    fun booleanValues(key:String,value:Boolean):Map<String,Any> = when(key) {
        MALL -> mapOf(MALL to value,mallAlias to false)
        timer -> mapOf(timer to value,timerAlias to value)
        in PlayerControlPolicy.authorGroups -> mapOf(key to value)+PlayerControlPolicy.authorGroups.getValue(key).associateWith { false }
        else -> mapOf(key to value)
    }
    fun progressKey(scope:PlayerControlPolicy.Scope)=PlayerControlPolicy.Option(scope,PlayerControlPolicy.Item.PROGRESS).key
    fun progressValues(key:String,value:Boolean,global:Boolean):Map<String,Any> {
        if(!global)return mapOf(key to value)
        return PlayerControlPolicy.Scope.entries.associate { scope ->
            val k=progressKey(scope); k to (if(k==key)value else true)
        }+mapOf(SettingsKeys.LEGACY_HIDE_PROGRESS to false,PlayerControlPolicy.MASTER to true)
    }
    fun preset(name:String,scope:PlayerControlPolicy.Scope,globalProgress:Boolean=false):Map<String,Any> {
        val options=PlayerControlPolicy.options.filter { it.item!=PlayerControlPolicy.Item.MALL_NAV }
        val counts=pairs.values.toSet()
        return when(name) {
            "progress" -> PlayerControlPolicy.Scope.entries.associate { progressKey(it) to true }+
                mapOf(PlayerControlPolicy.MASTER to true,SettingsKeys.LEGACY_HIDE_PROGRESS to true)
            "reset" -> options.associate { it.key to false }+legacy.associateWith { false }
            "clear" -> options.filter { it.scope==scope }.associate { it.key to (it.key !in counts) }+
                mapOf(PlayerControlPolicy.MASTER to true,(if(scope==PlayerControlPolicy.Scope.HOME)SettingsKeys.LEGACY_CLEAR_SCREEN else SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR) to true)
            "playback" -> options.filter { it.scope==scope }.associate { it.key to (it.item.group!="播放控件" && it.item!=PlayerControlPolicy.Item.SERIES_BACK && it.key !in counts) }+
                mapOf(PlayerControlPolicy.MASTER to true,(if(scope==PlayerControlPolicy.Scope.HOME)SettingsKeys.LEGACY_CLEAR_SCREEN else SettingsKeys.LEGACY_HIDE_SERIES_TOOLBAR) to false,SettingsKeys.LEGACY_HIDE_PROGRESS to false)+
                (if(globalProgress) mapOf(progressKey(PlayerControlPolicy.Scope.entries.first { it!=scope }) to true) else emptyMap())
            else -> emptyMap()
        }
    }
}
