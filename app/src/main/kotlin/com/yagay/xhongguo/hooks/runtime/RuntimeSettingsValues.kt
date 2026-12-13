package com.yagay.xhongguo.hooks

/** Typed immutable read view of one captured preference revision. Every
 * feature configured in a pass sees the same values, including mode/quality. */
internal class RuntimeSettingsValues(values:Map<String,*>) {
    private val values=com.yagay.xhongguo.HomeCategoryPolicy.canonicalize(values).mapValues { (_,value)-> if(value is Set<*>)value.toSet() else value }
    val keys:Set<String> get()=values.keys
    override fun equals(other:Any?):Boolean=other is RuntimeSettingsValues && values==other.values
    override fun hashCode():Int=values.hashCode()
    fun getBoolean(key:String,default:Boolean=com.yagay.xhongguo.SettingsRegistry.defaultBoolean(key))=values[key] as? Boolean ?: default
    fun doubleTapMode(key:String)=com.yagay.xhongguo.VideoGesturePolicy.mode(key,values)
    fun navigationEnabled()=getBoolean(com.yagay.xhongguo.PlayerControlPolicy.NAVIGATION_MASTER,getBoolean(com.yagay.xhongguo.PlayerControlPolicy.MASTER,false))
    fun getInt(key:String,default:Int=com.yagay.xhongguo.SettingsRegistry.defaultInt(key))=values[key] as? Int ?: default
    fun normalizedInt(key:String)=com.yagay.xhongguo.SettingsRegistry.normalizeInt(key,getInt(key))
    fun getFloat(key:String,default:Float=com.yagay.xhongguo.SettingsRegistry.defaultFloat(key))=(values[key] as? Float)?.takeIf { it.isFinite() } ?: default
}
