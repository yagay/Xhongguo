package com.yagay.xhongguo.hooks

import java.lang.reflect.Method

/** The SDK signatures below are present in both supplied official APKs.
 * Capability checks and live operations consume the same contract. */
internal object PlaybackSdkContract {
    private const val VIDEO_MODEL="com.ss.ttvideoengine.model.IVideoModel"
    private const val RESOLUTION=NativeHookContract.RESOLUTION
    private const val SEEK_CALLBACK="com.ss.ttvideoengine.SeekCompletionListener"
    data class Quality(val model:Method,val current:Method,val supported:Method,val config:Method)
    private val qualityCache=object:LinkedHashMap<Class<*>,Quality?>(8,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Quality?>)=size>16
    }
    @Synchronized fun quality(type:Class<*>?):Quality? {
        if(type==null)return null
        if(qualityCache.containsKey(type))return qualityCache[type]
        return resolveQuality(type).also { qualityCache[type]=it }
    }
    private fun resolveQuality(type:Class<*>):Quality? {
        val model=ContractResolver.method(type,"getIVideoModel",VIDEO_MODEL) ?: return null
        val current=ContractResolver.method(type,"getCurrentResolution",RESOLUTION) ?: return null
        // The model is an interface. Resolve its public abstract API here,
        // invoke that interface method on the actual model instance at runtime.
        val supported=runCatching { model.returnType.getMethod("getSupportResolutions") }.getOrNull()
            ?.takeIf { it.parameterCount==0 && it.returnType.isArray &&
                it.returnType.componentType?.name==RESOLUTION } ?: return null
        val config=ContractResolver.method(type,"configResolution","void",RESOLUTION) ?: return null
        return Quality(model,current,supported,config)
    }
    fun duration(engine:Any)= (ContractResolver.value(engine,"getDuration","int") as? Number)?.toLong()
    fun position(engine:Any,duration:Long):Long? =
        (ContractResolver.value(engine,"getCurrentPlaybackTimeAsync","int") as? Number)?.toLong()
            ?.takeIf { it in 0L..(duration.coerceAtLeast(0L)+5000L) }
            ?: (ContractResolver.value(engine,"getCurrentPlaybackTime","int") as? Number)?.toLong()
    fun hasTimeline(type:Class<*>?)=type!=null &&
        ContractResolver.method(type,"getDuration","int")!=null &&
        (ContractResolver.method(type,"getCurrentPlaybackTime","int")!=null ||
            ContractResolver.method(type,"getCurrentPlaybackTimeAsync","int")!=null)
    fun state(engine:Any?)=(ContractResolver.value(engine,"getPlaybackState","int") as? Number)?.toInt()
    fun videoId(engine:Any?)=(ContractResolver.value(engine,"getVideoID","java.lang.String") as? String)
        ?.trim()?.takeIf { it.isNotBlank() && it!="null" && it!="0" }
    fun seek(type:Class<*>):Method?=ContractResolver.method(type,"seekTo","void","int",SEEK_CALLBACK)
        ?.takeIf { it.parameterTypes[1].isInterface } ?: ContractResolver.method(type,"seekTo","void","int")
}
