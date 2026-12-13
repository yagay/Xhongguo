package com.yagay.xhongguo

/** User opt-in only. Stable native KMP page/business IDs, never text or obfuscated class identities. */
internal object OfficialSettingsCleanupPolicy {
    const val MASTER="official_settings_cleanup"
    const val PREFIX="official_settings_item:"
    const val LIMIT=256
    private val hex=Regex("[a-f0-9]{24}")
    fun identity(key:String):String? {
        if(!key.startsWith(PREFIX) || key.length>130)return null
        val body=key.removePrefix(PREFIX)
        val id=body.substringBefore('|')
        val title=body.substringAfter('|',"")
        return id.takeIf { hex.matches(it) && title.isNotBlank() && title.length<=50 &&
            title.none { c->c.isISOControl() || c=='|' } }
    }
    fun isDynamic(key:String)=identity(key)!=null
    private val business=Regex("[A-Za-z0-9_.:/-]{1,128}")
    fun supportsPage(page:String)=page=="settings_root"
    fun record(page:String,id:String,title:CharSequence?):String? {
        if(!supportsPage(page) || !business.matches(id))return null
        val label=title?.toString()?.filterNot { it.isISOControl() || it=='|' }?.trim()?.take(50).orEmpty()
        if(label.isBlank())return null
        val raw="kmp-settings|"+page+"|"+id
        val identity=java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it.toInt() and 255) }
        return (PREFIX+identity+"|"+label).takeIf(::isDynamic)
    }
    fun unique(records:List<String?>):Map<Int,String> {
        val counts=records.mapNotNull { it?.let(::identity) }.groupingBy { it }.eachCount()
        return records.mapIndexedNotNull { i,key->key?.takeIf { counts[identity(it)]==1 }?.let { i to it } }.toMap()
    }
    fun removed(records:Map<Int,String>,selected:Set<String>,size:Int):Set<Int> {
        val ids=selected.mapNotNull(::identity).toSet()
        val matches=records.filter { (i,key)->i in 0 until size && identity(key) in ids }.keys
        return if(matches.size>=size)emptySet() else matches
    }
    fun newKeys(proposed:Collection<String>,existing:Collection<String>):List<String> {
        val ids=existing.mapNotNull(::identity).toSet()
        return proposed.filter(::isDynamic).distinctBy(::identity).filter { identity(it) !in ids }
            .take((LIMIT-ids.size).coerceAtLeast(0))
    }
    @Volatile var discovered:Map<String,String> = emptyMap()
        private set
    @Synchronized fun remember(keys:Collection<String>) {
        val next=keys.sorted().filter(::isDynamic).distinctBy(::identity).take(LIMIT)
            .associateWith { it.substringAfter('|') }
        if(next!=discovered)discovered=next
    }
}
