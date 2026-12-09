package com.yagay.xhongguo

import kotlin.math.roundToInt

/** Shared numeric contract for the editor, settings transport and native player. */
internal object PlaybackSpeedPolicy {
    const val ENABLED="default_speed"
    const val VALUE="default_speed_value"
    const val LOCK="default_speed_lock"
    const val MIN_PERCENT=75
    const val MAX_PERCENT=300
    val presets=listOf(.75f,1f,1.25f,1.5f,1.75f,2f,2.5f,3f)
    fun percent(value:Float):Int=if(value.isFinite())
        (value.coerceIn(MIN_PERCENT/100f,MAX_PERCENT/100f)*100f).roundToInt() else 100
    fun normalize(value:Float):Float=percent(value)/100f
    fun valid(value:Float)=value.isFinite() && value in MIN_PERCENT/100f..MAX_PERCENT/100f
    fun format(value:Float):String=String.format(java.util.Locale.US,"%.2f",normalize(value))
    fun mode(enabled:Boolean,locked:Boolean)=if(!enabled)0 else if(locked)2 else 1
    val labels=listOf("跟随官方倍速","自定义默认倍速","锁定自定义倍速")
    fun values(mode:Int,value:Float):Map<String,Any> = mapOf(ENABLED to (mode!=0),LOCK to (mode==2),VALUE to normalize(value))
}
