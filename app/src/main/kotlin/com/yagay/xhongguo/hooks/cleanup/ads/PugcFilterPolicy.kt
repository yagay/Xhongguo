package com.yagay.xhongguo.hooks

// Adapted from https://github.com/yagay/Xhongguo/tree/2b7397f4567a1711e2fd52058756619bd691a2f0.

import java.lang.reflect.Method
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

internal object PugcFilterPolicy {
    private val modelTypes = setOf(
        "com.dragon.read.component.shortvideo.data.ugc.SaaSUgcPostData",
        "com.dragon.read.component.shortvideo.data.ugc.SaaSUgcPostDataWrapper",
        "com.dragon.read.component.shortvideo.data.ugc.SaaSSeriesUgcPostDataWrapper",
    )
    private val typeCache = ConcurrentHashMap<Class<*>, Boolean>()
    private val dataCache = ConcurrentHashMap<Class<*>, Optional<Method>>()

    private fun isPugcType(clazz: Class<*>): Boolean = typeCache.getOrPut(clazz) {
        generateSequence(clazz) { it.superclass }.any { it.name in modelTypes }
    }

    fun isPugcModel(model: Any?): Boolean {
        if (model == null) return false
        if (isPugcType(model.javaClass)) return true
        val getter = dataCache.getOrPut(model.javaClass) {
            Optional.ofNullable(runCatching {
                model.javaClass.getMethod("getVideoData").takeIf {
                    it.returnType.name == "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
                }
            }.getOrNull())
        }.orElse(null) ?: return false
        val data = runCatching { getter.invoke(model) }.getOrNull() ?: return false
        return isPugcType(data.javaClass)
    }

}
