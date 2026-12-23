package com.yagay.xhongguo

/** Shared persisted settings transaction; no Android Bundle default coercion.
 * Existing keys, compatibility values and schema 1 backups are preserved. */
internal object SettingsTransaction {
    enum class Mode { UPDATE, RESTORE, LEGACY }
    private const val CONTINUOUS="in_app_continuous_playback"
    private const val MINI="in_app_mini_player"
    data class Plan(val writes:Map<String,Any>,val removals:Set<String>)
    fun known(key:String)=SettingsRegistry.typeOf(key,true)!=null
    fun snapshot(values:Map<String,*>,strictSpeed:Boolean=false):Map<String,Any> =
        HomeCategoryPolicy.canonicalize(values.mapNotNull { (key,value)->
            if(value!=null && SettingsRegistry.validValue(key,value,strictSpeed,true))key to value else null
        }.toMap())
    fun plan(current:Map<String,*>,incoming:Map<String,*>,mode:Mode,strictSpeed:Boolean=true,freezeNavigation:Boolean=true,freezeGestures:Boolean=true):Plan? {
        val writes=linkedMapOf<String,Any>()
        for((key,value) in incoming) {
            if(!SettingsRegistry.validValue(key,value,strictSpeed,true)) {
                if(mode==Mode.LEGACY)continue
                return null
            }
            writes[key]=value!!
        }
        val legacyHomeKeys=(current.keys+writes.keys).filterTo(linkedSetOf()) { HomeCategoryPolicy.legacyCanonical(it)!=null }
        val normalizedIncoming=HomeCategoryPolicy.canonicalize(writes).toMap()
        val normalizedCurrent=HomeCategoryPolicy.canonicalize(current)
        writes.clear();writes.putAll(LinkedHashMap(normalizedIncoming))
        if(mode!=Mode.RESTORE)for(key in HomeCategoryPolicy.keys) {
            if(key !in writes && key !in current) {
                val old=normalizedCurrent[key] as? Boolean ?:continue
                writes[key]=old
            }
        }
        // Native ID aliases may retain an old title in a backup. Editing any
        // one alias must update the same identity atomically; reject conflicts.
        if(mode==Mode.UPDATE) {
            fun alias(key:String):Pair<Boolean,String>? {
                val base=SurfaceAllowlist.legacy(key)
                if(!MineMenuPolicy.isDynamicKey(base) && !MineMenuPolicy.isShortcutKey(base))return null
                val token=MineMenuPolicy.token(base)?.takeIf { it.startsWith("@id:") || it.startsWith("@enum:") } ?:return null
                return key.startsWith(SurfaceAllowlist.PREFIX) to token
            }
            val groups=writes.keys.mapNotNull { key->alias(key)?.let { it to key } }.groupBy({it.first},{it.second})
            for((token,keys) in groups) {
                val value=keys.map { writes[it] }.distinct().singleOrNull() ?:return null
                for(existing in current.keys)if(alias(existing)==token)writes[existing]=value
            }
        }
        // Old installs/backup files inherit the previous shared master until
        // it is changed. Freeze that old value atomically before separating it.
        if(freezeNavigation && mode==Mode.UPDATE && PlayerControlPolicy.MASTER in writes &&
            PlayerControlPolicy.NAVIGATION_MASTER !in current && PlayerControlPolicy.NAVIGATION_MASTER !in writes) {
            writes[PlayerControlPolicy.NAVIGATION_MASTER]=current[PlayerControlPolicy.MASTER] as? Boolean ?: false
        }
        // A restore uses only incoming settings, never stale values from the previous backup.
        // When editing a new orientation for the first time, freeze the other orientation from the old settings.
        if(mode==Mode.RESTORE || (freezeGestures && writes.keys.any { it in VideoGesturePolicy.keys })) {
            val source=if(mode==Mode.RESTORE)writes.toMap() else current+writes
            for((key,value) in VideoGesturePolicy.migrate(source))if(key !in writes && (mode==Mode.RESTORE || key !in current))writes[key]=value
        }
        val allKeys=(current.keys.filter(::known)+writes.keys).toSet()
        val officialKeys=if(mode==Mode.RESTORE)writes.keys else allKeys
        if(VideoMenuPolicy.discoveredIds(officialKeys).size>VideoMenuPolicy.LIMIT)return null
        val officialIdentities=officialKeys.mapNotNull(OfficialSettingsCleanupPolicy::identity)
        if(officialIdentities.size>OfficialSettingsCleanupPolicy.LIMIT || officialIdentities.distinct().size!=officialIdentities.size)return null
        val homeKeys=if(mode==Mode.RESTORE)writes.keys else allKeys
        val homeIdentities=homeKeys.mapNotNull(HomeCategoryPolicy::identity)
        if(homeIdentities.size>HomeCategoryPolicy.LIMIT || homeIdentities.distinct().size!=homeIdentities.size)return null
        if(allKeys.count(MineMenuPolicy::isShortcutKey)>100 && mode!=Mode.RESTORE)return null
        if(allKeys.count(MineMenuPolicy::isDynamicKey)>500 && mode!=Mode.RESTORE)return null
        if(mode==Mode.RESTORE && (writes.keys.count(MineMenuPolicy::isShortcutKey)>100 ||
                writes.keys.count(MineMenuPolicy::isDynamicKey)>500))return null
        if(writes[CONTINUOUS]==true && writes[MINI]==true) {
            if(mode==Mode.UPDATE)return null
            writes[MINI]=false
        } else if(writes[CONTINUOUS]==true)writes[MINI]=false
        else if(writes[MINI]==true)writes[CONTINUOUS]=false
        val removals=if(mode==Mode.RESTORE)current.keys.filterTo(linkedSetOf()) { known(it) && it !in writes } else linkedSetOf()
        return Plan(writes,removals+legacyHomeKeys)
    }
    /** A malformed known value invalidates the entire remote snapshot;
     * unknown provider metadata is ignored, never written into host prefs. */
    fun mirror(current:Map<String,*>,remote:Map<String,*>):Plan? {
        for((key,value) in remote)if(known(key) && !SettingsRegistry.validValue(key,value,false,true))return null
        if(VideoMenuPolicy.discoveredIds(remote.keys).size>VideoMenuPolicy.LIMIT)return null
        val canonical=HomeCategoryPolicy.canonicalize(remote)
        val writes=linkedMapOf<String,Any>()
        for((key,value) in canonical) {
            if(!known(key))continue
            if(current[key]!=value)writes[key]=value!!
        }
        return Plan(writes,current.keys.filterTo(linkedSetOf()) { known(it) && it !in canonical })
    }
    fun backupValue(key:String,value:Any):Any?=when(SettingsRegistry.typeOf(key,true)) {
        SettingsRegistry.ValueType.BOOLEAN->value.takeIf { it is Boolean }
        SettingsRegistry.ValueType.INTEGER->(value as? Number)?.let {
            val n=it.toInt()
            n.takeIf { _->it.toDouble()==n.toDouble() && SettingsRegistry.validInt(key,n) }
        }
        SettingsRegistry.ValueType.FLOAT->(value as? Number)?.toFloat()?.takeIf { SettingsRegistry.validSpeed(it) }
        null->null
    }
}
