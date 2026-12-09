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
    /** Single supported-resolution read for both native and legacy model adapters. */
    fun highestResolution(model:Any,contract:Quality?=null,legacy:Boolean=false):Any? {
        val getter=contract?.supported?.takeIf { it.declaringClass.isInstance(model) }
            ?: (if(legacy)ContractResolver.legacyNoArg(model.javaClass,"getSupportResolutions") else null)
            ?: return null
        val values=getter.invoke(model) as? Array<*> ?: return null
        return if(legacy)ResolutionPolicy.highestLegacy(values.asIterable()) else ResolutionPolicy.highest(values)
    }
    private data class ReadMethods(val duration:Method?,val asyncPosition:Method?,val position:Method?,val state:Method?,val videoId:Method?,
        val loaded:Method?,val speed:Method?)
    private val readCache=object:LinkedHashMap<Class<*>,ReadMethods>(16,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,ReadMethods>)=size>32
    }
    @Synchronized private fun reads(type:Class<*>):ReadMethods=readCache.getOrPut(type) {
        ReadMethods(ContractResolver.method(type,"getDuration","int"),
            ContractResolver.method(type,"getCurrentPlaybackTimeAsync","int"),
            ContractResolver.method(type,"getCurrentPlaybackTime","int"),
            ContractResolver.method(type,"getPlaybackState","int"),
            ContractResolver.method(type,"getVideoID","java.lang.String"),
            ContractResolver.legacyNoArg(type,"getLoadedProgress"),
            ContractResolver.legacyNoArg(type,"getPlaybackSpeed"))
    }
    private fun value(method:Method?,engine:Any)=runCatching { method?.invoke(engine) }.getOrNull()
    fun duration(engine:Any)=(value(reads(engine.javaClass).duration,engine) as? Number)?.toLong()
    fun position(engine:Any,duration:Long):Long? {
        val methods=reads(engine.javaClass)
        return (value(methods.asyncPosition,engine) as? Number)?.toLong()
            ?.takeIf { it in 0L..(duration.coerceAtLeast(0L)+5000L) }
            ?: (value(methods.position,engine) as? Number)?.toLong()
    }
    fun freshNavigationPosition(engine:Any):Long? {
        for(name in arrayOf("getCurrentPlaybackTimeAsync","getCurrentPlaybackTime")) {
            val position=(ContractResolver.legacyValue(engine,name) as? Number)?.toLong()
            if(position!=null && position>=0L)return position
        }
        return null
    }
    fun hasTimeline(type:Class<*>?)=type!=null && reads(type).let { it.duration!=null && (it.position!=null || it.asyncPosition!=null) }
    fun loadedPercent(engine:Any)=(value(reads(engine.javaClass).loaded,engine) as? Number)?.toInt()?.takeIf { it in 0..100 }
    fun speed(engine:Any)=(value(reads(engine.javaClass).speed,engine) as? Number)?.toFloat()?.takeIf { it.isFinite() && it>0f && it<=10f }
    fun state(engine:Any?)=engine?.let { (value(reads(it.javaClass).state,it) as? Number)?.toInt() }
    fun videoId(engine:Any?)=(engine?.let { value(reads(it.javaClass).videoId,it) } as? String)
        ?.trim()?.takeIf { it.isNotBlank() && it!="null" && it!="0" }
    fun seek(type:Class<*>):Method?=ContractResolver.method(type,"seekTo","void","int",SEEK_CALLBACK)
        ?.takeIf { it.parameterTypes[1].isInterface } ?: ContractResolver.method(type,"seekTo","void","int")
}
