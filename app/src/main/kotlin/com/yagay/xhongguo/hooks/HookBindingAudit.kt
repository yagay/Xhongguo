package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import com.yagay.xhongguo.LogUtil

internal class HookBindingAudit {
    val observers=NativeHookDispatcher(this)
    private var installed = 0
    private var missing = 0
    private var failed = 0
    private val counts = mutableMapOf<String, Int>()
    fun count(id: String): Int = counts[id] ?: 0
    fun methods(type: Class<*>, name: String, id: String,
                install: (Method, Int) -> Unit): Int {
        if (name.isBlank()) return 0
        val methods = try {
            ClassMemberIndex.declaredMethods(type).filter { it.name == name &&
                !Modifier.isAbstract(it.modifiers) }
                .sortedBy { it.toGenericString() }
        } catch (e: Throwable) {
            failed++
            LogUtil.warn("Hook审计: inspect $id " + type.name + "#" + name + " " + e)
            return 0
        }
        if (methods.isEmpty()) {
            missing++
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
    @Synchronized fun hasEquivalent(signature:String,ids:Set<String>):Boolean =
        registrations.any { it.second==signature && it.first in ids }
    @Synchronized fun shared(id:String,signature:String,owner:String) {
        if((owner to signature) !in registrations)return
        if(!registrations.add(id to signature))return
        NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.REGISTERED)
        FeatureTrace.route(id,Stage.REGISTERED,signature+" shared="+owner)
        counts[id]=count(id)+1
    }
    @Synchronized fun attempt(id: String, signature: String, install: () -> Unit): Boolean {
        return try {
        val key = id to signature
        if (key in registrations) return true
        NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.DISCOVERED)
        FeatureTrace.route(id,Stage.DISCOVERY,signature)
        install()
        NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.REGISTERED)
        FeatureTrace.route(id,Stage.REGISTERED,signature)
        registrations.add(key)
        installed++
        counts[id] = count(id) + 1
        true
    } catch (e: Throwable) {
        failed++
        NativeContractRegistry.mark(id,signature,NativeContractRegistry.State.FAILED)
        FeatureTrace.route(id,Stage.ERROR,signature+" "+e.javaClass.simpleName)
        LogUtil.warn("Hook审计: 安装失败 $id $signature " + e.javaClass.name + ": " + e.message)
        false
        }
    }
    fun report() {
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
