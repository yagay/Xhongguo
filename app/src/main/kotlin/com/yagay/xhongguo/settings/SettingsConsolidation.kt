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
    val aliases = pairs.values.toSet()+PlayerControlPolicy.authorAliases+setOf(mallAlias,timerAlias,"default_speed_value","download_limit_values",VideoGesturePolicy.REVEAL)
    fun primary(key:String) = pairs.entries.firstOrNull { it.value==key }?.key
        ?: PlayerControlPolicy.authorGroups.entries.firstOrNull { key in it.value }?.key ?: when(key) {
        mallAlias -> MALL
        timerAlias -> timer
        VideoGesturePolicy.REVEAL -> SettingsKeys.DISABLE_DOUBLE_TAP
        "default_speed_value" -> "default_speed"
        "download_limit_values" -> "download_limit_unlimit"
        else -> key
    }
    fun mallDisabled(read:(String)->Boolean)=mallDisabled(read(PlayerControlPolicy.MASTER),read)
    fun mallDisabled(navigationEnabled:Boolean,read:(String)->Boolean)=read(MALL) || (navigationEnabled && read(mallAlias))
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
    /** Only canonical common controls are copied; normalize composite alias values. */
    fun copyScope(source:PlayerControlPolicy.Scope,read:(String)->Boolean):Map<String,Boolean> {
        val target=PlayerControlPolicy.Scope.entries.first { it!=source }
        val options=PlayerControlPolicy.options.filter { it.scope==source && it.key !in PlayerControlPolicy.navigationKeys &&
            it.key !in SettingsCatalog.progressKeys && it.key !in aliases }
        val out=linkedMapOf<String,Boolean>()
        for(option in options) {
            val destination=PlayerControlPolicy.Option(target,option.item)
            if(destination.key !in PlayerControlPolicy.keys)continue
            val key=option.key
            val next=destination.key
            val writes=when {
                key in pairs -> modeValues(next,mode(read(key),read(pairs.getValue(key))))
                key in PlayerControlPolicy.authorGroups -> booleanValues(next,PlayerControlPolicy.authorHidden(key,read))
                else -> mapOf(next to read(key))
            }
            for((k,v) in writes)out[k]=v as Boolean
        }
        return out
    }
    private val playbackEntrances=setOf(PlayerControlPolicy.Item.SERIES_BACK,PlayerControlPolicy.Item.SPEED_ENTRY,
        PlayerControlPolicy.Item.SERIES_MORE,PlayerControlPolicy.Item.SERIES_SELECTOR,PlayerControlPolicy.Item.SERIES_SELECTOR_ARROW,
        PlayerControlPolicy.Item.ALBUM_ENTRY,PlayerControlPolicy.Item.ALBUM_ICON,PlayerControlPolicy.Item.ALBUM_NAME,
        PlayerControlPolicy.Item.ALBUM_COUNT,PlayerControlPolicy.Item.ALBUM_ARROW,PlayerControlPolicy.Item.FULL_SERIES,
        PlayerControlPolicy.Item.WATCH_FULLSCREEN,PlayerControlPolicy.Item.CLEAR_SCREEN_ENTRY)
    @Suppress("UNUSED_PARAMETER")
    fun preset(name:String,scope:PlayerControlPolicy.Scope,globalProgress:Boolean=false):Map<String,Any> {
        val options=PlayerControlPolicy.options.filter { it.key !in PlayerControlPolicy.navigationKeys &&
            it.key !in SettingsCatalog.progressKeys }
        val aliasKeys=aliases
        return when(name) {
            "progress" -> PlayerControlPolicy.Scope.entries.associate { progressKey(it) to true }+
                mapOf(PlayerControlPolicy.MASTER to true,SettingsKeys.LEGACY_HIDE_PROGRESS to true)
            "reset" -> options.associate { it.key to false }
            "clear","playback" -> options.filter { it.scope==scope }.associate {
                it.key to (it.key !in aliasKeys && (name=="clear" || it.item !in playbackEntrances))
            }+mapOf(PlayerControlPolicy.MASTER to true)
            else -> emptyMap()
        }
    }
}
