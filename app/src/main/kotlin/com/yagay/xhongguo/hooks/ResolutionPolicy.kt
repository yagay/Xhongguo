package com.yagay.xhongguo.hooks

/** CN 74232 Resolution enum names. Never use ordinal: 540p is declared after 4K. */
internal object ResolutionPolicy {
    fun rank(name: String?): Int = when (name?.substringBefore('_')) {
        "L" -> if (name.startsWith("L_Standard")) 240 else -1
        "Standard" -> 360
        "High" -> 480
        "H" -> if (name.startsWith("H_High")) 540 else -1
        "SuperHigh" -> 720
        "ExtremelyHigh" -> 1080
        "ExtremelyHighPlus" -> 1081
        "TwoK" -> 1440
        "FourK" -> 2160
        "EightK" -> 4320
        else -> -1
    }
    fun highest(values: Array<*>): Any? =
        values.filter { rank((it as? Enum<*>)?.name) > 0 }
            .maxByOrNull { rank((it as? Enum<*>)?.name) }
    /** A prior preparation can be reused only if it is still a candidate
     * from this model and this native selector. No ordinal or VID guessing. */
    fun balanced(candidates:List<Any>,original:Any,preload:Boolean,prepared:Any?,requested:Any?):Any? =
        if(preload)original.takeIf { c->candidates.any { it===c } }
        else listOfNotNull(prepared,requested).firstOrNull { c->candidates.any { it===c } }
            ?: highest(candidates.toTypedArray())
}
