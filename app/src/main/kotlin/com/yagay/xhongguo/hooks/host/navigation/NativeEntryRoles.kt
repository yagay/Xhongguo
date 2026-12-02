package com.yagay.xhongguo.hooks

/** Symbolic proof of the original native sharing transaction. Evidence
 * from the feed and adapter is joined only by exact shared method roles. */
internal object NativeEntryRoles {
    data class Access(val getter:String,val current:String,val player:String)
    data class Entry(val open:String,val pause:String,val cache:String,val access:Access,val context:String)
    data class Adapter(val pause:String,val cache:String,val restore:String,val access:Access)
    data class Evidence(val entries:List<Entry>,val adapters:List<Adapter>)
    data class Match(val open:String,val pause:String,val cache:String,val restore:String,val access:Access,val context:String) {
        fun encode()=listOf(open,pause,cache,restore,access.getter,access.current,access.player,context).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=8 || p.any { it.isBlank() || it.length>512 } ||
                    !p[6].startsWith("L") || !p[6].endsWith(";"))return null
                return Match(p[0],p[1],p[2],p[3],Access(p[4],p[5],p[6]),p[7])
            }
        }
    }
    fun join(entries:Collection<Entry>,adapters:Collection<Adapter>):List<Match> =
        entries.flatMap { e->adapters.filter { a->e.pause==a.pause && e.cache==a.cache && e.access==a.access }.map { a->
            Match(e.open,e.pause,e.cache,a.restore,e.access,e.context)
        } }.distinct()
}
