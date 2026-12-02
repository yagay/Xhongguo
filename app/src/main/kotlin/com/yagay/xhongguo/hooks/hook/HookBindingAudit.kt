package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import com.yagay.xhongguo.LogUtil

internal class HookBindingAudit {
    val observers=NativeHookDispatcher(this)
    private val portResults=linkedMapOf<String,HookPortResult.Result>()
    @Synchronized fun recordPort(id:String,result:HookPortResult.Result) { portResults[id]=result }
    @Synchronized fun portResults():Map<String,HookPortResult.Result> {
        val summary=linkedMapOf<String,HookPortResult.Result>()
        for((id,result) in portResults) {
            val role=id.removePrefix("startup:")
            val canonical=if(role.startsWith("native-install:") || role.startsWith("ad:"))role else id
            // Keep the DEX publication result once it exists; legacy startup
            // attempts must not overwrite evidence for a dynamically found role.
            if(id!=canonical && portResults.containsKey(canonical))continue
            summary[canonical]=result
        }
        return summary
    }
    @Synchronized fun portResult(id:String)=portResults[id]
    @Synchronized fun allRegistered(vararg ids:String)=ids.isNotEmpty() && ids.all { count(it)>0 }
    private var installed = 0
    private var missing = 0
    private var missingSequence=0L
    @Synchronized fun missingRevision()=missingSequence
    private var failed = 0
    private val counts = mutableMapOf<String, Int>()
    @Synchronized fun count(id: String): Int = counts[id] ?: 0
    @Synchronized fun hasPrefix(prefix:String):Boolean = counts.any { it.key.startsWith(prefix) && it.value>0 }
    fun methods(type: Class<*>, name: String, id: String,
                install: (Method, Int) -> Unit): Int {
        if (name.isBlank()) return 0
        val methods = try {
            ClassMemberIndex.declaredMethods(type).filter { it.name == name &&
                !Modifier.isAbstract(it.modifiers) }
                .sortedBy { it.toGenericString() }
        } catch (e: Throwable) {
            synchronized(this) { failed++;failureRevision++ }
            LogUtil.warn("Hook审计: inspect $id " + type.name + "#" + name + " " + e)
            return 0
        }
        if (methods.isEmpty()) {
            synchronized(this) { missing++;missingSequence++ }
            FeatureTrace.route(id,Stage.MISSING,type.name+"#"+name)
            LogUtil.info("Hook审计: 未匹配 $id " + type.name + "#" + name)
        }
        var count = 0
        for ((index, method) in methods.withIndex()) {
            if (attempt(id, method.toGenericString()) { install(method, index) }) count++
        }
        return count
    }
    private val registrations = HashSet<Pair<String,String>>()
    private val pending = HashSet<Pair<String,String>>()
    private val unresolved=linkedSetOf<Pair<String,String>>()
    private var failureRevision=0L
    @Synchronized fun failureRevision()=failureRevision
    @Synchronized fun unresolvedRoutes():Set<String> = unresolved.mapTo(linkedSetOf()) { it.first }
    @Synchronized fun hasEquivalent(signature:String,ids:Set<String>):Boolean =
        registrations.any { it.second==signature && it.first in ids }
    @Synchronized fun shared(id:String,signature:String,owner:String):Boolean {
        if((owner to signature) !in registrations)return false
        if(!registrations.add(id to signature))return true
        unresolved.remove(id to signature)
        counts[id]=count(id)+1
        runCatching {
            NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.REGISTERED)
            FeatureTrace.route(id,Stage.REGISTERED,signature+" shared="+owner)
        }
        return true
    }
    @Synchronized fun attempt(id: String, signature: String, install: () -> Unit): Boolean {
        val key = id to signature
        if (key in registrations) return true
        if (!pending.add(key)) { failureRevision++;return false }
        return try {
        runCatching {
            NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.DISCOVERED)
            FeatureTrace.route(id,Stage.DISCOVERY,signature)
        }
        install()
        registrations.add(key)
        unresolved.remove(key)
        installed++
        counts[id] = count(id) + 1
        runCatching {
            NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.REGISTERED)
            FeatureTrace.route(id,Stage.REGISTERED,signature)
        }
        true
    } catch (e: Throwable) {
        failed++
        unresolved.add(key)
        failureRevision++
        runCatching {
            NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.FAILED)
            FeatureTrace.route(id,Stage.ERROR,signature+" "+e.javaClass.simpleName)
            LogUtil.warn("Hook审计: 安装失败 $id $signature " + e.javaClass.name + ": " + e.message)
        }
        false
        } finally { pending.remove(key) }
    }
    fun report() {
        val status=portResults()
        LogUtil.info("Hook端口状态: "+HookPortResult.State.entries.joinToString(",") { state->state.name+"="+status.values.count { it.state==state } }+" unresolved="+status.filterValues { it.retry }.keys.joinToString())
        LogUtil.info("Hook审计: helper installed=$installed missing=$missing failed=$failed contracts="+NativeContractRegistry.summary()+" physical="+NativeHookRegistrar.physicalSummary())
    }
    companion object {
        fun instanceVoid(method: Method, vararg params: String): Boolean =
            method.returnType == Void.TYPE && !Modifier.isStatic(method.modifiers) &&
                !Modifier.isAbstract(method.modifiers) &&
                method.parameterTypes.map { it.name } == params.toList()
        fun videoEvent(method: Method): Boolean = when (method.name) {
            "onEnginePlayStart" -> instanceVoid(method,
                "com.ss.android.videoshop.api.VideoStateInquirer",
                "com.ss.android.videoshop.entity.PlayEntity", "int")
            "onVideoPlay", "onVideoPause", "onVideoReleased", "onFirstPlayStart" -> instanceVoid(method,
                "com.ss.android.videoshop.api.VideoStateInquirer",
                "com.ss.android.videoshop.entity.PlayEntity")
            else -> false
        }
    }
}
