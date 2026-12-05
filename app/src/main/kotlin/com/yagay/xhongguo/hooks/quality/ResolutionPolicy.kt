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
    /** Legacy adapters may expose display strings, but share the canonical enum ranking. */
    fun rankLegacy(value:Any?):Int {
        if(value==null)return Int.MIN_VALUE
        val enumName=(value as? Enum<*>)?.name
        val canonical=rank(enumName)
        if(canonical>0)return canonical
        val label=(enumName.orEmpty()+" "+value.toString()).lowercase()
        if("auto" in label || "undefine" in label)return Int.MIN_VALUE
        return when {
            "eightk" in label || "8k" in label -> 4320
            "fourk" in label || "4k" in label || "2160" in label ->2160
            "twok" in label || "2k" in label || "1440" in label ->1440
            "extremelyhighplus" in label || "1080p+" in label ->1081
            "extremelyhigh" in label || "1080" in label ->1080
            "superhigh" in label || "720" in label ->720
            "h_high" in label || "540" in label ->540
            enumName.equals("High",true) || " 480p" in " $label" ->480
            "l_standard" in label || "240" in label ->240
            "standard" in label || "360" in label ->360
            else->((ContractResolver.legacyValue(value,"getIndex") as? Number)?.toInt() ?: 0)-10000
        }
    }
    /** Actual, supplied and native-allowed values must agree by identity.
     * Keep original order and ranking; never trust an enum ordinal. */
    fun candidates(supplied:Array<*>,actual:Array<*>,allowed:List<*>):List<Any> {
        val supported=java.util.IdentityHashMap<Any,Boolean>()
        val permitted=java.util.IdentityHashMap<Any,Boolean>()
        for(value in actual)if(value!=null)supported[value]=true
        for(value in allowed)if(value!=null)permitted[value]=true
        val seen=java.util.IdentityHashMap<Any,Boolean>()
        return buildList {
            for(value in supplied)if(value!=null && supported.containsKey(value) &&
                permitted.containsKey(value) && rank((value as? Enum<*>)?.name)>0 &&
                seen.put(value,true)==null)add(value)
        }
    }
    fun highest(values:Array<*>):Any?=highest(values.asIterable())
    fun highest(values:Iterable<*>):Any?=highestBy(values,0) { rank((it as? Enum<*>)?.name) }
    fun highestLegacy(values:Iterable<*>):Any?=highestBy(values,Int.MIN_VALUE,::rankLegacy)
    private fun highestBy(values:Iterable<*>,minimum:Int,ranking:(Any?)->Int):Any? {
        var best:Any?=null
        var bestRank=minimum
        for(value in values) {
            if(value==null)continue
            val rank=ranking(value)
            if(rank>bestRank) { best=value;bestRank=rank }
        }
        return best
    }
    /** A prior preparation can be reused only if it is still a candidate
     * from this model and this native selector. No ordinal or VID guessing. */
    fun balanced(candidates:List<Any>,original:Any,preload:Boolean,prepared:Any?,requested:Any?):Any? =
        if(preload)original.takeIf { c->candidates.any { it===c } }
        else listOfNotNull(prepared,requested).firstOrNull { c->candidates.any { it===c } }
            ?: highest(candidates)
}
