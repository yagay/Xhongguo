package com.yagay.xhongguo

/** Preserve the existing boolean for backups and upgrades. */
internal object VideoGesturePolicy {
    const val REVEAL="double_tap_reveal_controls"
    const val MENU="video_menu_reveal_controls"
    const val OFFICIAL=0
    const val DISABLED=1
    const val TOGGLE=2
    const val COMMENT=3
    const val PLAY_PAUSE=4
    const val PORTRAIT="double_tap_mode_portrait"
    const val LANDSCAPE="double_tap_mode_landscape"
    const val OLD_PORTRAIT="double_tap_open_comment_portrait"
    const val OLD_LANDSCAPE="double_tap_open_comment_landscape"
    val keys=setOf(PORTRAIT,LANDSCAPE)
    val legacyKeys=setOf(SettingsKeys.DISABLE_DOUBLE_TAP,REVEAL,OLD_PORTRAIT,OLD_LANDSCAPE)
    val labels=arrayOf("官方默认点赞","禁用双击","切换显示／隐藏控件","打开评论区","播放／暂停")
    fun normalize(mode:Int)=mode.takeIf { it in labels.indices } ?: OFFICIAL
    fun key(landscape:Boolean)=if(landscape)LANDSCAPE else PORTRAIT
    fun mode(key:String,values:Map<String,*>):Int {
        val stored=values[key] as? Int
        if(stored!=null && stored in labels.indices)return stored
        val comment=if(key==LANDSCAPE)OLD_LANDSCAPE else OLD_PORTRAIT
        return if(values[comment]==true)COMMENT else read(values[SettingsKeys.DISABLE_DOUBLE_TAP]==true,values[REVEAL]==true)
    }
    /** Preserve old precedence independently for each orientation. Explicit new values always win. */
    fun migrate(values:Map<String,*>):Map<String,Int> = keys.associateWith { mode(it,values) }
    fun values(key:String,mode:Int):Map<String,Int> = mapOf(key to normalize(mode))
    fun read(disable:Boolean,reveal:Boolean)=if(reveal)TOGGLE else if(disable)DISABLED else OFFICIAL
    fun values(mode:Int)=mapOf(SettingsKeys.DISABLE_DOUBLE_TAP to (mode!=OFFICIAL),REVEAL to (mode==TOGGLE))
}
