package com.yagay.xhongguo.hooks

/** Rank only exact quality labels verified by the SDK enum. Unknown labels
 * cannot justify a substitution. Equal resolution retains native selection. */
internal object DownloadQualityPolicy {
    private val label=Regex("(240|360|480|540|720|1080|1440|2160|4320)p(?: (?:50fps|60fps|120fps|HDR))?")
    private val alias=mapOf("1080p+" to 1081,"2k" to 1440,"4k" to 2160,"8k" to 4320)
    fun rank(value:String?):Int {
        if(value==null)return -1
        val name=value.trim().lowercase(java.util.Locale.ROOT)
        alias[name]?.let { return it }
        if(name in setOf("2k 50fps","2k 60fps","2k 120fps","2k hdr"))return 1440
        if(name in setOf("4k 50fps","4k 60fps","4k 120fps","4k hdr"))return 2160
        label.matchEntire(name.replace(" hdr"," HDR"))?.let { return it.groupValues[1].toInt() }
        return ResolutionPolicy.rank(value)
    }
    /** Existing selected object must belong by identity to one and only one
     * episode group. Never synthesize a URL, resolution or download record. */
    fun <T:Any> choose(original:T,groups:List<List<T>>,quality:(T)->String?):T {
        val matches=groups.filter { items->items.any { it===original } }
        if(matches.size!=1)return original
        var best=original
        var bestRank=rank(quality(original))
        if(bestRank<=0)return original
        for(candidate in matches.single()) {
            val r=rank(quality(candidate))
            if(r>bestRank) { best=candidate;bestRank=r }
        }
        return best
    }
}
