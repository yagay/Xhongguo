package com.yagay.xhongguo

/** Presentation only; no runtime Hook behavior is changed. */
internal object PanelPreferences {
    const val ENTRY="video_longpress_settings"
    const val MODE="panel_mode"
    const val HEIGHT="panel_height"
    const val DIM="panel_dim"
    const val DENSITY="panel_density"
    const val DRAG="panel_drag"
    const val REMEMBER="panel_remember_height"
    const val OUTSIDE="panel_outside_close"
    const val POSITION="panel_remember_position"
    const val STATUS="panel_show_compat"
    val booleans=setOf(DRAG,REMEMBER,OUTSIDE,POSITION,STATUS)
    val defaultOn=setOf(DRAG,REMEMBER,OUTSIDE,STATUS)
    val ints=setOf(MODE,HEIGHT,DIM,DENSITY)
    val keys=booleans+ints
    fun visible(key:String,standalone:Boolean,entryEnabled:Boolean)=key !in keys || (standalone && entryEnabled)
}
