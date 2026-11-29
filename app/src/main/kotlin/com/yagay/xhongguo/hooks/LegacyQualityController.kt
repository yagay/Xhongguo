package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import java.util.WeakHashMap

/** Legacy compatibility adapter, never the authoritative modern selector. */
internal class LegacyQualityController(private val names:()->TargetNames.Names,private val enabled:()->Boolean) {
    val engineResolutions=java.util.Collections.synchronizedMap(WeakHashMap<Any,Any>())
    val controllerResolutions=java.util.Collections.synchronizedMap(WeakHashMap<Any,Any>())
    fun resolutionRank(resolution:Any?)=ResolutionPolicy.rankLegacy(resolution)

    fun findHighestResolution(model: Any?): Any? {
        if (model == null) return null
        return try {
            val getter=ContractResolver.legacyNoArg(model.javaClass,"getSupportResolutions") ?: return null
            val array = getter.invoke(model) ?: return null
            val count = java.lang.reflect.Array.getLength(array)
            ResolutionPolicy.highestLegacy(Iterable { (0 until count).asSequence()
                .map { java.lang.reflect.Array.get(array,it) }.iterator() })
        } catch (e: Throwable) {
            LogUtil.warn("最高画质：读取支持清晰度失败: $e")
            null
        }
    }

    fun rememberAndApplyHighestResolution(engine: Any?, model: Any?) {
        if (engine == null || model == null) return
        val highest = findHighestResolution(model) ?: return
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


}
