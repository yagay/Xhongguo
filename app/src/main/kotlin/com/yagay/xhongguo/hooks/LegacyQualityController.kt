package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Modifier

/** Audited legacy native bridge. The common quality policy owns the revision;
 * a cached choice is only evidence for the exact model that supplied it. */
internal class LegacyQualityController(private val names:()->TargetNames.Names,private val enabled:()->Boolean) {
    private val engines=QualityBindingCore()
    private val controllers=QualityBindingCore()
    private fun eligible()=enabled() && !NativePlaybackQuality.installed() && !TargetNames.isUniversal(names())
    fun resolutionRank(resolution:Any?)=ResolutionPolicy.rankLegacy(resolution)
    fun findHighestResolution(model:Any?):Any?=model?.let {
        runCatching { PlaybackSdkContract.highestResolution(it,legacy=true) }.getOrNull()
    }
    private fun liveModel(engine:Any):Any?=runCatching {
        PlaybackSdkContract.quality(engine.javaClass)?.model?.invoke(engine)
    }.getOrNull()
    private fun applyEngine(engine:Any,resolution:Any) {
        if(!eligible())return
        val method=PlaybackSdkContract.quality(engine.javaClass)?.config
            ?.takeIf { it.parameterTypes[0].isInstance(resolution) }
            ?: ClassMemberIndex.publicMethods(engine.javaClass).singleOrNull {
                it.name=="configResolution" && it.parameterCount==1 &&
                    it.parameterTypes[0].isInstance(resolution) && it.returnType==Void.TYPE &&
                    !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic
            } ?: return
        method.invoke(engine,resolution)
        LogUtil.incr("maxQualityApply")
    }
    fun rememberAndApplyHighestResolution(engine:Any?,model:Any?) {
        if(engine==null || model==null)return
        val highest=findHighestResolution(model) ?: return
        val revision=NativePlaybackQuality.policyRevision()
        engines.bind(engine,model,highest)
        if(NativePlaybackQuality.policyValid(revision) && engines.choice(engine,liveModel(engine))===highest)
            FeatureFaultGuard.run("quality-legacy-engine") { applyEngine(engine,highest) }
    }
    fun applyHighestViaController(controller:Any?,highest:Any?):Boolean {
        if(controller==null || highest==null || !eligible() || names().resolutionApplyMethod.isBlank())return false
        return runCatching {
            var clazz:Class<*>?=controller.javaClass
            var target:java.lang.reflect.Method?=null
            while(clazz!=null && target==null) {
                val candidates=ClassMemberIndex.declaredMethods(clazz).filter {
                    it.name==names().resolutionApplyMethod && it.parameterCount==1 &&
                        it.parameterTypes[0].isInstance(highest) &&
                        !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic
                }
                if(candidates.size>1)return false
                target=candidates.singleOrNull()?.apply { isAccessible=true }
                clazz=clazz.superclass
            }
            target?.invoke(controller,highest) ?: if(target==null)return false else Unit
            LogUtil.incr("maxQualityNativeApply")
            true
        }.getOrDefault(false)
    }
    fun applyHighestToKnownEngines() {
        if(!enabled())return
        if(!eligible()) { NativePlaybackQuality.apply();return }
        val revision=NativePlaybackQuality.policyRevision()
        for((controller,model,highest) in controllers.snapshot()) {
            if(!NativePlaybackQuality.policyValid(revision))return
            if(controllers.choice(controller,model)===highest)applyHighestViaController(controller,highest)
        }
        for((engine,_,highest) in engines.snapshot()) {
            if(!NativePlaybackQuality.policyValid(revision))return
            if(engines.choice(engine,liveModel(engine))===highest)
                FeatureFaultGuard.run("quality-legacy-engine") { applyEngine(engine,highest) }
        }
    }
    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar) {
        if(NativePlaybackQuality.installed() || names().resolutionController.isBlank())return
        try {
            val controllerClass=Class.forName(names().resolutionController,false,classLoader)
            val engineField=controllerClass.getDeclaredField(names().resolutionEngineField).apply { isAccessible=true }
            val direct=names().resolutionApplyMethod.isBlank()
            fun engine(controller:Any?)=runCatching { controller?.let(engineField::get) }.getOrNull()
            for((index,name) in names().resolutionModelMethods.withIndex()) {
                registrar.methods(controllerClass,name,"maxQualityModel_"+index) { chain ->
                    val controller=chain.thisObject
                    val model=chain.getArg(0)
                    val highest=findHighestResolution(model)
                    val revision=NativePlaybackQuality.policyRevision()
                    val before=engine(controller)
                    val target=if(direct)before else controller
                    val evidence=if(direct)engines else controllers
                    val scope=target?.let { evidence.begin(it,model,highest) }
                    val result=try { chain.proceed() } catch(error:Throwable) {
                        if(target!=null && scope!=null)evidence.abort(target,scope)
                        throw error
                    }
                    FeatureFaultGuard.run("quality-legacy-model") {
                        val after=if(direct)engine(controller) else controller
                        if(target!=null && scope!=null && !evidence.commit(target,scope))return@run
                        if(after!=null && after!==target) {
                            if(target!=null)evidence.remove(target)
                            evidence.bind(after,model,highest)
                        }
                        if(after==null || highest==null || !eligible() || !NativePlaybackQuality.policyValid(revision))return@run
                        val live=if(direct)liveModel(after) else model
                        if(evidence.choice(after,live)!==highest)return@run
                        if(direct)applyEngine(after,highest) else applyHighestViaController(after,highest)
                    }
                    result
                }
            }
            if(direct) {
                val engineClass=Class.forName(NativeHookContract.ENGINE,false,classLoader)
                registrar.methods(engineClass,"configResolution","maxQualityConfig") { chain ->
                    val engine=chain.thisObject
                    val replacement=if(eligible() && engine!=null)engines.choice(engine,liveModel(engine)) else null
                    val args=if(replacement!=null && chain.getArg(0)!==replacement)
                        chain.args.toTypedArray().apply { this[0]=replacement } else null
                    // Native proceed is not inside an exception fallback. It is invoked once.
                    if(args!=null) {
                        LogUtil.incr("maxQualityOverride")
                        chain.proceed(args)
                    } else chain.proceed()
                }
            }
        } catch(error:Throwable) {
            FeatureTrace.route("quality-legacy-model",FeatureTrace.Stage.ERROR,error.javaClass.simpleName)
        }
    }
}
