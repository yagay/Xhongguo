package com.yagay.xhongguo.hooks

/** Typed immutable read view of one captured preference revision. Every
 * feature configured in a pass sees the same values, including mode/quality. */
internal class RuntimeSettingsValues(values:Map<String,*>) {
    private val values=values.toMap()
    fun getBoolean(key:String,default:Boolean)=values[key] as? Boolean ?: default
    fun getInt(key:String,default:Int)=values[key] as? Int ?: default
    fun getFloat(key:String,default:Float)=values[key] as? Float ?: default
}
