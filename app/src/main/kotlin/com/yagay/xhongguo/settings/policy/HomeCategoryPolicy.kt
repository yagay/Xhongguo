package com.yagay.xhongguo

/** Native enum identity is the only matching key; title is display metadata. */
internal object HomeCategoryPolicy {
    const val PREFIX="player_control_home_dynamic_tab:"
    const val LIMIT=64
    private val nativeName=Regex("[A-Za-z_][A-Za-z0-9_]{0,63}")
    private val known=mapOf("video_episode" to "album_tab","short_story_feed" to "album_tab","follow" to "follow_tab","follow_feed" to "follow_tab",
        "motion_comic_feed" to "comic_tab","comic_series" to "comic_tab","dynamic_comic" to "comic_tab",
        "real_person_feed" to "real_tab","real_person_series" to "real_tab","video_feed" to "recommend_tab")
    val keys=known.values.map { "player_control_home_"+it }.toSet()
    fun knownKey(name:String?)=known[name?.lowercase(java.util.Locale.ROOT)]?.let { "player_control_home_"+it }
    private fun rawIdentity(key:String):String? {
        if(!key.startsWith(PREFIX) || key.length>160)return null
        val rest=key.removePrefix(PREFIX)
        val name=rest.substringBefore(':')
        val label=rest.substringAfter(':',"")
        if(!nativeName.matches(name) || label.isBlank() || label.length>40 ||
            label.any { it.isISOControl() || it==':' })return null
        return name
    }
    fun identity(key:String):String?=rawIdentity(key)?.takeIf { knownKey(it)==null }
    fun legacyCanonical(key:String):String?=rawIdentity(key)?.let(::knownKey)
    // An explicitly saved established switch wins over a previously
    // auto-discovered alias. Preserve the alias value only when it is the
    // sole stored preference; the display title is never a matching key.
    fun <T> canonicalize(values:Map<String,T>):Map<String,T> {
        if(values.keys.none { legacyCanonical(it)!=null })return values
        val result=LinkedHashMap(values)
        for((key,value) in values.toSortedMap()) {
            val canonical=legacyCanonical(key) ?:continue
            if(!result.containsKey(canonical))result[canonical]=value
            result.remove(key)
        }
        return result
    }
    fun isDynamic(key:String)=identity(key)!=null
    fun candidate(name:String?,title:String?):String? {
        if(name==null || !nativeName.matches(name) || knownKey(name)!=null)return null
        val label=title.orEmpty().filterNot { it.isISOControl() || it==':' }.trim().take(40).ifBlank { name.take(40) }
        return (PREFIX+name+":"+label).takeIf(::isDynamic)
    }
    @Volatile var discovered:Map<String,String> = emptyMap()
        private set
    @Synchronized fun remember(keys:Collection<String>) {
        val next=keys.sorted().filter(::isDynamic).distinctBy(::identity).take(LIMIT)
            .associateWith { it.removePrefix(PREFIX).substringAfter(':') }
        if(next!=discovered)discovered=next
    }
    fun key(name:String?,configured:Collection<String> = discovered.keys):String? =
        knownKey(name) ?: name?.let { n->configured.singleOrNull { identity(it)==n } }
    fun newKeys(proposed:Collection<String>,existing:Collection<String>):List<String> {
        val current=existing.mapNotNull(::identity).toSet()
        return proposed.filter(::isDynamic).distinctBy(::identity).filter { identity(it) !in current }
            .take((LIMIT-current.size).coerceAtLeast(0))
    }
}
