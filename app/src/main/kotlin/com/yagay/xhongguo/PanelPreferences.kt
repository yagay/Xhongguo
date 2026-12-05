package com.yagay.xhongguo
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
    val ints=setOf(MODE,HEIGHT,DIM,DENSITY)
    val booleans=setOf(DRAG,REMEMBER,OUTSIDE,POSITION,STATUS)
    val keys=ints+booleans
    val defaultOn=setOf(DRAG,REMEMBER,OUTSIDE,STATUS)
    fun defaultInt(key:String)=when(key){HEIGHT->90;DIM->40;else->0}
    fun valid(key:String,value:Int)=when(key){MODE,DENSITY->value in 0..2;HEIGHT->value in 30..100;DIM->value in 0..80;else->false}
    fun visible(key:String,entryEnabled:Boolean,standalone:Boolean=true)=key !in keys || (standalone && entryEnabled)
}
