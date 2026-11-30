package com.yagay.xhongguo.hooks

/** Typed immutable read view of one captured preference revision. Every
 * feature configured in a pass sees the same values, including mode/quality. */
internal class RuntimeSettingsValues(values:Map<String,*>) {
    private val values=values.mapValues { (_,value)-> if(value is Set<*>)value.toSet() else value }
    val keys:Set<String> get()=values.keys
    override fun equals(other:Any?):Boolean=other is RuntimeSettingsValues && values==other.values
    override fun hashCode():Int=values.hashCode()
    fun getBoolean(key:String,default:Boolean)=values[key] as? Boolean ?: default
    fun getInt(key:String,default:Int)=values[key] as? Int ?: default
    fun getFloat(key:String,default:Float)=values[key] as? Float ?: default
}
