package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker

import com.yagay.xhongguo.LogUtil
import java.util.WeakHashMap

/** Legacy compatibility adapter, never the authoritative modern selector. */
internal class LegacyQualityController(private val names:()->TargetNames.Names,private val enabled:()->Boolean) {
    private val engineResolutions=java.util.Collections.synchronizedMap(WeakHashMap<Any,Any>())
    private val controllerResolutions=java.util.Collections.synchronizedMap(WeakHashMap<Any,Any>())
    fun resolutionRank(resolution:Any?)=ResolutionPolicy.rankLegacy(resolution)

    fun findHighestResolution(model: Any?): Any? {
        if (model == null) return null
        return try {
            PlaybackSdkContract.highestResolution(model,legacy=true)
        } catch (e: Throwable) {
            LogUtil.warn("最高画质：读取支持清晰度失败: $e")
            null
        }
    }

    fun rememberAndApplyHighestResolution(engine: Any?, model: Any?) {
        if (engine == null || model == null) return
        val highest = findHighestResolution(model) ?: return
        rememberAndApply(engine,highest)
    }

    private fun rememberAndApply(engine:Any,highest:Any) {
        try {
            engineResolutions[engine] = highest
            LogUtil.info("最高画质：检测到 ${highest} rank=${resolutionRank(highest)}")
        } catch (_: Throwable) {}
        if (!enabled()) return
        try {
            applyEngine(engine,highest)
        } catch (e: Throwable) {
            LogUtil.warn("最高画质：应用失败: $e")
        }
    }

    private fun applyEngine(engine:Any,resolution:Any) {
        val method=PlaybackSdkContract.quality(engine.javaClass)?.config
            ?.takeIf { it.parameterTypes[0].isInstance(resolution) }
            ?: ClassMemberIndex.publicMethods(engine.javaClass).singleOrNull {
                it.name=="configResolution" && it.parameterCount==1 &&
                    it.parameterTypes[0].isInstance(resolution) && it.returnType==Void.TYPE &&
                    !java.lang.reflect.Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic
            } ?: return
        method.invoke(engine,resolution)
        LogUtil.incr("maxQualityApply")
    }

    fun applyHighestViaController(controller: Any?, highest: Any?): Boolean {
        if (controller == null || highest == null || names().resolutionApplyMethod.isBlank()) return false
        return try {
            var clazz: Class<*>? = controller.javaClass
            var target: java.lang.reflect.Method? = null
            while (clazz != null && target == null) {
                target = clazz.declaredMethods.firstOrNull {
                    it.name == names().resolutionApplyMethod && it.parameterCount == 1 &&
                        it.parameterTypes[0].isInstance(highest)
                }?.apply { isAccessible = true }
                clazz = clazz.superclass
            }
            if (target == null) return false
            target.invoke(controller, highest)
            LogUtil.info("最高画质：原生控制器 ${names().resolutionApplyMethod}($highest)")
            LogUtil.incr("maxQualityNativeApply")
            true
        } catch (e: Throwable) {
            LogUtil.warn("最高画质：原生控制器应用失败: $e")
            false
        }
    }

    fun applyHighestToKnownEngines() {
        if (!enabled()) return
        if (TargetNames.isUniversal(names()) || NativePlaybackQuality.installed()) {
            NativePlaybackQuality.apply()
            return
        }

        val controllers = try {
            synchronized(controllerResolutions) { controllerResolutions.entries.map { it.key to it.value } }
        } catch (_: Throwable) { emptyList() }
        for ((controller, highest) in controllers) applyHighestViaController(controller, highest)

        val engines = try {
            synchronized(engineResolutions) { engineResolutions.entries.map { it.key to it.value } }
        } catch (_: Throwable) { emptyList() }
        for ((engine, highest) in engines) {
            try {
                applyEngine(engine,highest)
            } catch (_: Throwable) {}
        }
    }


    /** Install only the previously verified legacy resolution contract. */
    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar) {
        fun ham(clazz:Class<*>,methodName:String,hookId:String,block:(XposedInterface.Chain)->Any?):Int =
            registrar.methods(clazz,methodName,hookId,block)
        fun hac(clazz:Class<*>,hookId:String,block:(XposedInterface.Chain)->Any?) =
            registrar.constructors(clazz,hookId,block)
        if (!NativePlaybackQuality.installed() && names().resolutionController.isNotBlank()) {
            try {
                val controllerClass = Class.forName(names().resolutionController, false, classLoader)
                val engineField = controllerClass.getDeclaredField(names().resolutionEngineField).apply { isAccessible = true }
                for ((methodIndex, methodName) in names().resolutionModelMethods.withIndex()) {
                    ham(controllerClass, methodName, "maxQualityModel_${methodIndex}") { chain ->
                        val controller = chain.thisObject
                        val model = try { chain.getArg(0) } catch (_: Throwable) { null }
                        val highest = findHighestResolution(model)

                        if (names().resolutionApplyMethod.isBlank()) {

                            try {
                                val engineBefore = if (controller != null) engineField.get(controller) else null
                                if(engineBefore!=null) {
                                    if(highest!=null)engineResolutions[engineBefore]=highest
                                    else engineResolutions.remove(engineBefore)
                                }
                            } catch (_: Throwable) {}
                        } else if(controller!=null) {
                            if(highest!=null)controllerResolutions[controller]=highest
                            else controllerResolutions.remove(controller)
                        }

                        val result = chain.proceed()
                        try {
                            if(highest==null && names().resolutionApplyMethod.isBlank() && controller!=null) {
                                engineField.get(controller)?.let { engineResolutions.remove(it) }
                            }
                            if (highest != null) {
                                LogUtil.info("最高画质：检测到 $highest rank=${resolutionRank(highest)}")
                                if (names().resolutionApplyMethod.isNotBlank()) {

                                    if (enabled()) applyHighestViaController(controller, highest)
                                } else {
                                    val engine = if (controller != null) engineField.get(controller) else null
                                    if(engine!=null)rememberAndApply(engine,highest)
                                }
                            }
                        } catch (e: Throwable) {
                            LogUtil.warn("最高画质：应用失败: $e")
                        }
                        result
                    }
                }

                if (names().resolutionApplyMethod.isBlank()) {
                    val engineClass = Class.forName("com.ss.ttvideoengine.TTVideoEngine", false, classLoader)
                    ham(engineClass, "configResolution", "maxQualityConfig") { chain ->
                        if (!enabled()) return@ham chain.proceed()
                        val engine = chain.thisObject
                        val highest = try { engineResolutions[engine] } catch (_: Throwable) { null }
                        if (highest == null) return@ham chain.proceed()
                        try {
                            val requested = chain.getArg(0)
                            if (requested !== highest) {
                                val args = chain.args.toTypedArray()
                                args[0] = highest
                                LogUtil.info("最高画质：拦截 $requested -> $highest")
                                LogUtil.incr("maxQualityOverride")
                                return@ham chain.proceed(args)
                            }
                        } catch (_: Throwable) {}
                        chain.proceed()
                    }
                    LogUtil.info("  ✓ 默认最高画质 ${names().resolutionController} + TTVideoEngine")
                } else {
                    LogUtil.info("  ✓ 默认最高画质 ${names().resolutionController}.${names().resolutionApplyMethod}（原生切画质链）")
                }
            } catch (e: Throwable) {
                LogUtil.warn("  默认最高画质 Hook 失败: $e")
            }
        }

    }

}
