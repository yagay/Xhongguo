package com.yagay.xhongguo

/** User opt-in only. Never reuse obfuscated identities across changed APKs. */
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
    fun record(fingerprint:String,producer:String,item:String,action:String,title:CharSequence?):String? {
        if(fingerprint.length<32 || listOf(producer,item,action).any { it.isBlank() })return null
        val label=title?.toString()?.filterNot { it.isISOControl() || it=='|' }?.trim()?.take(50).orEmpty()
        if(label.isBlank())return null
        val raw=listOf(fingerprint,producer,item,action).joinToString("|")
        val id=java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            .take(12).joinToString("") { "%02x".format(it.toInt() and 255) }
        return (PREFIX+id+"|"+label).takeIf(::isDynamic)
    }
    /** The actual APK uses many model subclasses constructed with no-arg
     * base constructor. Include their runtime native type, not just the base.
     * Both native list builders use the same identity namespace. */
    fun nativeRecord(fingerprint:String,base:String,model:String,callback:String?,title:CharSequence?):String? {
        if(base==model && callback==null)return null
        return record(fingerprint,"official-settings-row",model,callback ?: "native-model",title)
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
