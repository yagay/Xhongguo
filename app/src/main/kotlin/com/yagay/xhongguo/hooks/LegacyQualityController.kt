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
            var best: Any? = null
            var bestRank = Int.MIN_VALUE
            for (i in 0 until count) {
                val r = java.lang.reflect.Array.get(array, i) ?: continue
                val rank = resolutionRank(r)
                if (rank > bestRank) {
                    bestRank = rank
                    best = r
                }
            }
            best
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
            val method = engine.javaClass.methods.firstOrNull {
                it.name == "configResolution" && it.parameterCount == 1 &&
                    it.parameterTypes[0].isInstance(highest)
            } ?: return
            method.invoke(engine, highest)
            LogUtil.incr("maxQualityApply")
        } catch (e: Throwable) {
            LogUtil.warn("最高画质：应用失败: $e")
        }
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
                val method = engine.javaClass.methods.firstOrNull {
                    it.name == "configResolution" && it.parameterCount == 1 &&
                        it.parameterTypes[0].isInstance(highest)
                } ?: continue
                method.invoke(engine, highest)
                LogUtil.incr("maxQualityApply")
            } catch (_: Throwable) {}
        }
    }


}
