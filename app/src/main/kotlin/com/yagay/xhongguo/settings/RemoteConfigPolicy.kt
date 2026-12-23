package com.yagay.xhongguo

/** Typed, atomic snapshot format. Metadata is never part of portable backups. */
internal object RemoteConfigPolicy {
    const val GROUP="runtime_config_v1"
    const val SCHEMA="_remote_schema"
    const val REVISION="_config_revision"
    const val VERSION=1
    data class Snapshot(val revision:Long,val values:Map<String,Any>)
    fun nextRevision(local:Long,remote:Long,now:Long=System.currentTimeMillis()):Long =
        maxOf(now,local.coerceIn(0L,Long.MAX_VALUE-1)+1,remote.coerceIn(0L,Long.MAX_VALUE-1)+1)
    fun decode(raw:Map<String,*>):Snapshot? {
        if(raw[SCHEMA]!=VERSION)return null
        val revision=raw[REVISION] as? Long ?: return null
        if(revision<=0L || revision==Long.MAX_VALUE)return null
        val values=linkedMapOf<String,Any>()
        for((key,value) in raw) {
            if(key==SCHEMA || key==REVISION)continue
            if(!SettingsTransaction.known(key))continue // future module version
            if(!SettingsRegistry.validValue(key,value,false,true))return null
            values[key]=value!!
        }
        if(VideoMenuPolicy.discoveredIds(values.keys).size>VideoMenuPolicy.LIMIT)return null
        val officialIdentities=values.keys.mapNotNull(OfficialSettingsCleanupPolicy::identity)
        if(officialIdentities.size>OfficialSettingsCleanupPolicy.LIMIT || officialIdentities.distinct().size!=officialIdentities.size)return null
        val homeIdentities=values.keys.mapNotNull(HomeCategoryPolicy::identity)
        if(homeIdentities.size>HomeCategoryPolicy.LIMIT || homeIdentities.distinct().size!=homeIdentities.size)return null
        if(values.keys.count(MineMenuPolicy::isShortcutKey)>100 ||
            values.keys.count(MineMenuPolicy::isDynamicKey)>500)return null
        if(values["in_app_continuous_playback"]==true && values["in_app_mini_player"]==true)return null
        return Snapshot(revision,HomeCategoryPolicy.canonicalize(values))
    }
    fun usable(snapshot:Snapshot?,localRevision:Long):Boolean = snapshot!=null && snapshot.revision>=localRevision
    fun encode(values:Map<String,*>,revision:Long):Map<String,Any> =
        SettingsTransaction.snapshot(values)+mapOf(SCHEMA to VERSION,REVISION to revision)
}
