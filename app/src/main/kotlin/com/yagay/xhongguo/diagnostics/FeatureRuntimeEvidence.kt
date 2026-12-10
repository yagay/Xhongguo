package com.yagay.xhongguo

import android.content.Context
import android.os.Bundle
import java.security.MessageDigest
import com.yagay.xhongguo.FeatureAvailabilityPolicy.State
import com.yagay.xhongguo.FeatureAvailabilityPolicy.Evidence
import com.yagay.xhongguo.FeatureTrace.Stage

/** Last observed execution, not a claim that the target is currently alive.
 * No provider writes from hooks; use the existing user-opened dashboard bridge. */
internal object FeatureRuntimeEvidence {
    private fun storage(ctx:Context)=ctx.getSharedPreferences(
        if(ctx.packageName==ModuleIdentity.PACKAGE)"feature_execution_v1"
        else ModuleIdentity.PREF_FILE+"_feature_execution_v1",Context.MODE_PRIVATE)

    fun configStamp(values:Map<String,*>):String {
        val canonical=SettingsTransaction.snapshot(values).toSortedMap().entries.joinToString("\n") {
            val v=it.value.toString()
            "${it.key.length}:${it.key}:${it.value.javaClass.simpleName}:${v.length}:$v"
        }
        return MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    fun classify(stages:Set<Stage>):Evidence=when {
        Stage.ERROR in stages && stages.any { it in setOf(Stage.REGISTERED,Stage.TRIGGERED,Stage.APPLIED) } -> Evidence(State.PARTIAL,"部分执行或注册；同时有异常")
        Stage.ERROR in stages -> Evidence(State.ERROR,"执行异常 · 查看 FEATURES.txt")
        Stage.APPLIED in stages && Stage.MISSING in stages -> Evidence(State.PARTIAL,"已观察执行；同时有缺失目标")
        Stage.APPLIED in stages -> Evidence(State.VERIFIED,"已观察生效 · 功能专属或独立路由执行证据")
        Stage.REGISTERED in stages && Stage.MISSING in stages -> Evidence(State.PARTIAL,"部分注册 · 仍有缺失目标")
        Stage.TRIGGERED in stages -> Evidence(State.TRIGGERED,"已触发 · 尚无实际修改证据")
        Stage.REGISTERED in stages -> Evidence(State.READY,"已注册 · 尚无实际修改证据")
        Stage.MISSING in stages -> Evidence(State.MISSING,"等待匹配 · 存在缺失目标")
        Stage.MATCHED in stages -> Evidence(State.MATCHED,"已匹配 · 等待注册")
        else -> Evidence(State.UNKNOWN,"尚无专属执行证据")
    }
    private fun readStored(ctx:Context,pkg:String,id:String,stamp:String):Map<String,Evidence> {
        val pref=storage(ctx)
        if(pref.getString("$pkg:identity",null)!=id || pref.getString("$pkg:config",null)!=stamp)return emptyMap()
        return pref.getStringSet("$pkg:keys",emptySet()).orEmpty().filter { it in FeatureAvailabilityRegistry.features }
            .mapNotNull { key ->
                val state=runCatching { State.valueOf(pref.getString("$pkg:$key:state","").orEmpty()) }.getOrNull()
                state?.let { key to Evidence(it,pref.getString("$pkg:$key:reason","").orEmpty()) }
            }.toMap()
    }
    @Synchronized fun read(ctx:Context,pkg:String,id:String):Map<String,Evidence> =
        readStored(ctx,pkg,id,configStamp(ModuleSettingsStore.prefs(ctx).all))

    fun merge(old:Evidence?,next:Evidence):Evidence =
        if(old?.state==State.VERIFIED && next.state in setOf(State.READY,State.TRIGGERED,State.MATCHED,State.UNKNOWN))old else next

    @Synchronized fun save(ctx:Context,pkg:String,id:String,stamp:String,values:Map<String,Evidence>) {
        if(stamp!=configStamp(ModuleSettingsStore.prefs(ctx).all))return
        val prior=readStored(ctx,pkg,id,stamp)
        val merged=prior.toMutableMap()
        val supported=FeatureAvailabilityRegistry.features
        for((key,next) in values)if(key in supported && next.state!=State.LOCAL && next.state!=State.UNSUPPORTED)
            merged[key]=merge(prior[key],next)
        if(merged==prior)return
        val pref=storage(ctx)
        val edit=pref.edit().putString("$pkg:identity",id).putString("$pkg:config",stamp)
            .putStringSet("$pkg:keys",merged.keys.toSet())
        for(key in pref.getStringSet("$pkg:keys",emptySet()).orEmpty()-merged.keys) {
            edit.remove("$pkg:$key:state");edit.remove("$pkg:$key:reason")
        }
        for((key,value) in merged) {
            edit.putString("$pkg:$key:state",value.state.name)
            edit.putString("$pkg:$key:reason",value.reason.take(240))
        }
        edit.commit()
    }
    @Synchronized fun transfer(ctx:Context,pkg:String,id:String):Bundle? {
        val stamp=configStamp(ModuleSettingsStore.prefs(ctx).all)
        val values=readStored(ctx,pkg,id,stamp)
        if(values.isEmpty())return null
        return Bundle().apply {
            putString("config",stamp)
            for((key,value) in values) {
                putString("$key:state",value.state.name);putString("$key:reason",value.reason)
            }
        }
    }
    fun accept(ctx:Context,pkg:String,id:String,data:Bundle?) {
        val bundle=data ?: return
        val stamp=bundle.getString("config") ?: return
        val values=FeatureAvailabilityRegistry.features.mapNotNull { key->
            val state=runCatching { State.valueOf(bundle.getString("$key:state").orEmpty()) }.getOrNull()
            state?.let { key to Evidence(it,bundle.getString("$key:reason").orEmpty()) }
        }.toMap()
        if(values.isNotEmpty())save(ctx,pkg,id,stamp,values)
    }
}
