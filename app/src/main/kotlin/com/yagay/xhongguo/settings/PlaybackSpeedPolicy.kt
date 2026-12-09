package com.yagay.xhongguo

import kotlin.math.roundToInt

/** Shared numeric contract for the editor, settings transport and native player. */
internal object PlaybackSpeedPolicy {
    const val ENABLED="default_speed"
    const val VALUE="default_speed_value"
    const val LOCK="default_speed_lock"
    const val EXPERIMENTAL="default_speed_experimental"
    const val MIN_PERCENT=25
    const val NORMAL_MAX_PERCENT=400
    const val MAX_PERCENT=1000
    val presets=listOf(.25f,.5f,.75f,1f,1.25f,1.5f,1.75f,2f,2.5f,3f,3.5f,4f)
    val experimentalPresets=listOf(5f,6f,8f,10f)
    fun maxPercent(experimental:Boolean)=if(experimental)MAX_PERCENT else NORMAL_MAX_PERCENT
    fun normalizeFor(value:Float,experimental:Boolean)=percent(value).coerceAtMost(maxPercent(experimental))/100f
    fun validFor(value:Float,experimental:Boolean)=valid(value) && value<=maxPercent(experimental)/100f
    fun percent(value:Float):Int=if(value.isFinite())
        (value.coerceIn(MIN_PERCENT/100f,MAX_PERCENT/100f)*100f).roundToInt() else 100
    fun normalize(value:Float):Float=percent(value)/100f
    fun valid(value:Float)=value.isFinite() && value in MIN_PERCENT/100f..MAX_PERCENT/100f
    fun format(value:Float):String=String.format(java.util.Locale.US,"%.2f",normalize(value))
    fun mode(enabled:Boolean,locked:Boolean)=if(!enabled)0 else if(locked)2 else 1
    val labels=listOf("跟随官方倍速","自定义默认倍速","锁定自定义倍速")
    fun values(mode:Int,value:Float,experimental:Boolean=false):Map<String,Any> = mapOf(ENABLED to (mode!=0),LOCK to (mode==2),VALUE to normalizeFor(value,experimental),EXPERIMENTAL to experimental)
}
