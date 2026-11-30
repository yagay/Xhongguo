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
    @Volatile private var controllerEngine:java.lang.reflect.Field?=null
    private fun eligible()=enabled() && !NativePlaybackQuality.installed() && !TargetNames.isUniversal(names())
    private fun findHighestResolution(model:Any?):Any?=model?.let {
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
    private fun applyHighestViaController(controller:Any?,highest:Any?):Boolean {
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
    private fun engine(controller:Any?)=runCatching { controller?.let { controllerEngine?.get(it) } }.getOrNull()
    fun applyHighestToKnownEngines() {
        if(!enabled())return
        if(!eligible()) { NativePlaybackQuality.apply();return }
        val revision=NativePlaybackQuality.policyRevision()
        for((controller,_,highest) in controllers.snapshot()) {
            if(!NativePlaybackQuality.policyValid(revision))return
            val receiver=engine(controller) ?: continue
            val model=liveModel(receiver)
            if(controllers.committedChoice(controller,receiver,model)===highest && engine(controller)===receiver)
                applyHighestViaController(controller,highest)
        }
        for((engine,_,highest) in engines.snapshot()) {
            if(!NativePlaybackQuality.policyValid(revision))return
            if(engines.committedChoice(engine,engine,liveModel(engine))===highest)
                FeatureFaultGuard.run("quality-legacy-engine") { applyEngine(engine,highest) }
        }
    }
    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar) {
        if(NativePlaybackQuality.installed() || names().resolutionController.isBlank())return
        try {
            val controllerClass=Class.forName(names().resolutionController,false,classLoader)
            controllerEngine=controllerClass.getDeclaredField(names().resolutionEngineField).apply {
                require(!Modifier.isStatic(modifiers));isAccessible=true
            }
            val direct=names().resolutionApplyMethod.isBlank()
            for((index,name) in names().resolutionModelMethods.withIndex()) {
                registrar.methods(controllerClass,name,"maxQualityModel_"+index) { chain ->
                    val controller=chain.thisObject
                    val model=chain.getArg(0)
                    val highest=findHighestResolution(model)
                    val revision=NativePlaybackQuality.policyRevision()
                    val before=engine(controller)
                    val scope=controller?.let { controllers.begin(it,model,highest) }
                    val binding=if(direct && before!=null)engines.begin(before,model,highest) else null
                    val result=try { chain.proceed() } catch(error:Throwable) {
                        if(controller!=null && scope!=null)controllers.abort(controller,scope)
                        if(before!=null && binding!=null)engines.abort(before,binding)
                        throw error
                    }
                    FeatureFaultGuard.run("quality-legacy-model") {
                        val receiver=engine(controller)
                        if(controller==null || scope==null || !controllers.commit(controller,scope,receiver)) {
                            if(before!=null && binding!=null)engines.abort(before,binding)
                            return@run
                        }
                        if(direct) {
                            if(before!=null && binding!=null) {
                                if(receiver===before) {
                                    if(!engines.commit(before,binding))return@run
                                } else engines.abort(before,binding)
                            }
                            if(receiver==null)return@run
                            val live=liveModel(receiver)
                            if(receiver!==before && (live==null || live===model) && engine(controller)===receiver &&
                                controllers.committed(controller,scope))engines.bindIfIdle(receiver,model,highest)
                            if(highest!=null && eligible() && NativePlaybackQuality.policyValid(revision) &&
                                controllers.committed(controller,scope) &&
                                engines.committedChoice(receiver,receiver,live)===highest)applyEngine(receiver,highest)
                        } else if(highest!=null && eligible() && NativePlaybackQuality.policyValid(revision)) {
                            val live=receiver?.let(::liveModel)
                            if(engine(controller)===receiver && (live==null || live===model) &&
                                controllers.committed(controller,scope))applyHighestViaController(controller,highest)
                        }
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
