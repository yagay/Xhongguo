package com.yagay.xhongguo

/** Preserve the existing boolean for backups and upgrades. */
internal object VideoGesturePolicy {
    const val REVEAL="double_tap_reveal_controls"
    const val MENU="video_menu_reveal_controls"
    const val OFFICIAL=0
    const val DISABLED=1
    const val TOGGLE=2
    val labels=arrayOf("官方默认点赞","禁用双击","切换显示／隐藏控件")
    fun read(disable:Boolean,reveal:Boolean)=if(reveal)TOGGLE else if(disable)DISABLED else OFFICIAL
    fun values(mode:Int)=mapOf(SettingsKeys.DISABLE_DOUBLE_TAP to (mode!=OFFICIAL),REVEAL to (mode==TOGGLE))
}
