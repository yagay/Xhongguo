package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Activity
import android.os.Looper
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import com.yagay.xhongguo.LogUtil

/** Bounded, read-only resolver. Never invoke a guessed obfuscated getter. */
internal object NativeBusinessResolver {
    const val MAIN = "com.dragon.read.pages.main.MainFragmentActivity"
    const val SERIES = "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"
    const val SERIES_DETAIL = "com.dragon.read.component.shortvideo.impl.seriesdetail.ShortSeriesDetailActivity"
    const val ALBUM_DETAIL = "com.dragon.read.component.shortvideo.impl.albumdetail.VideoAlbumDetailActivity"
    val seriesWindowActivities=listOf(SERIES,SERIES_DETAIL,ALBUM_DETAIL)
    private const val DETAIL = "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel"
    private const val ENGINE = "com.ss.ttvideoengine.TTVideoEngine"
    enum class Page { FEED, SERIES, UNKNOWN }
    private data class Shape(val fields: List<Field>, val methods: List<Method>)
    // Bounded process-local LRU. A weak value vanished under memory pressure
    // even while its native class remained loaded, causing repeated reflection.
    private val shapes = object : LinkedHashMap<Class<*>, Shape>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Class<*>, Shape>?): Boolean = size > 128
    }
    @Synchronized private fun shape(type: Class<*>): Shape {
        shapes[type]?.let { return it }
        val fields = ArrayList<Field>()
        var cursor: Class<*>? = type
        repeat(5) {
            val c = cursor ?: return@repeat
            if (c.name.startsWith("android.") || c.name.startsWith("java.") ||
                c.name.startsWith("androidx.")) { cursor = null; return@repeat }
            fields.addAll(runCatching { ClassMemberIndex.fields(c) }.getOrDefault(emptyList())
                .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }.take(128))
            cursor = c.superclass
        }
        val methods = runCatching { ClassMemberIndex.publicMethods(type) }.getOrDefault(emptyList())
            .filter { !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic }
        val value = Shape(fields, methods)
        shapes[type] = value
        return value
    }
    private data class NoArgKey(val type:Class<*>,val name:String)
    private val noArgs=object:LinkedHashMap<NoArgKey,List<Method>>(128,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<NoArgKey,List<Method>>)=size>384
    }
    @Synchronized private fun zeroArg(type:Class<*>,name:String):List<Method> {
        val key=NoArgKey(type,name)
        return noArgs.getOrPut(key) { shape(type).methods.filter {
            it.name==name && it.parameterCount==0 && it.returnType!=Void.TYPE
        } }
    }
    fun noArg(type: Class<*>, name: String, returns: ((Class<*>) -> Boolean)? = null): Method? {
        val matches=zeroArg(type,name)
        return if(returns==null)matches.singleOrNull() else matches.filter { returns(it.returnType) }.singleOrNull()
    }
    private fun read(field: Field, owner: Any): Any? =
        runCatching { field.isAccessible = true; field.get(owner) }.getOrNull()
    private data class TypedFieldKey(val owner:Class<*>,val name:String)
    private val typedFields=object:LinkedHashMap<TypedFieldKey,List<Field>>(64,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<TypedFieldKey,List<Field>>)=size>192
    }
    @Synchronized private fun typed(type:Class<*>,name:String):List<Field> =
        typedFields.getOrPut(TypedFieldKey(type,name)) {
            shape(type).fields.filter { NativeMetadataAccess.extendsType(it.type,name) }
        }
    fun fieldsOf(owner: Any?, typeName: String): List<Any> {
        if (owner == null) return emptyList()
        val found = ArrayList<Any>()
        for (f in typed(owner.javaClass,typeName)) {
            val value = read(f, owner) ?: continue
            if (found.none { it === value }) found.add(value)
        }
        return found
    }
    private fun businessField(f: Field): Boolean {
        val n = f.type.name
        return !f.type.isArray && !n.startsWith("java.") && !n.startsWith("android.") &&
            !n.startsWith("androidx.") && !n.startsWith("kotlin.") &&
            !n.startsWith("com.ss.ttvideoengine.") && !f.type.isEnum && !f.type.isInterface
    }
    private fun modelId(model: Any): String? =
        shape(model.javaClass).fields.singleOrNull { it.name == "vid" }
            ?.let { read(it, model)?.toString() }?.takeIf { it.isNotBlank() && it != "null" }
    fun seriesPresenter(activity: Activity, engine: Any?): Any? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        val candidates = ArrayList<Any>()
        for (f in shape(activity.javaClass).fields.filter(::businessField).take(96)) {
            val value = read(f, activity) ?: continue
            if (value === activity || candidates.any { it === value }) continue
            if (shape(value.javaClass).fields.any {
                    NativeMetadataAccess.extendsType(it.type, NativeMetadataAccess.VIDEO) ||
                        NativeMetadataAccess.extendsType(it.type, DETAIL)
                }) candidates.add(value)
        }
        val id = NativePlaybackSession.videoId(engine)
        if (id != null) {
            val exact = candidates.filter { p ->
                fieldsOf(p, NativeMetadataAccess.VIDEO).any { modelId(it) == id }
            }
            if (exact.size == 1) return exact[0]
            if (exact.size > 1) return null
        }
        return candidates.singleOrNull()
    }
    fun pager(presenter: Any?): Any? {
        if (presenter == null) return null
        val candidates = ArrayList<Any>()
        for (f in shape(presenter.javaClass).fields) {
            if (!NativeMetadataAccess.extendsType(f.type, "androidx.viewpager.widget.ViewPager") &&
                !NativeMetadataAccess.extendsType(f.type, "androidx.viewpager2.widget.ViewPager2")) continue
            val value = read(f, presenter) ?: continue
            if (candidates.any { it === value }) continue
            if (noArg(value.javaClass, "getCurrentItem") { it == Integer.TYPE } != null &&
                noArg(value.javaClass, "getAdapter") != null) candidates.add(value)
        }
        return candidates.singleOrNull()
    }
    fun boundEngine(candidate: Any?): Any? {
        if (candidate == null) return null
        if (NativeMetadataAccess.extendsType(candidate.javaClass, ENGINE)) return candidate
        // For delegated SDK receivers, absence or ambiguity is authoritative.
        // Never fall back to a getter that may create a decoder.
        if(VideoShopEngineRead.applies(candidate))return VideoShopEngineRead.read(candidate)
        // 74767 getTTVideoEngine() can invoke the engine factory. Never call it
        // as a probe. Read the existing field on a verified wrapper instead.
        val hasGetter=listOf("getVideoEngine","getTTVideoEngine").any { name->
            noArg(candidate.javaClass,name) { NativeMetadataAccess.extendsType(it,ENGINE) }!=null
        }
        val hasWrapper=noArg(candidate.javaClass,"getSurfaceHolder")!=null &&
            shape(candidate.javaClass).methods.any { it.name=="pause" && it.parameterCount==0 && it.returnType==Void.TYPE } &&
            shape(candidate.javaClass).methods.any { it.name in setOf("resume","play") && it.parameterCount==0 && it.returnType==Void.TYPE }
        if(hasGetter || hasWrapper) {
            if(hasWrapper)NativeHostContractResolver.existingEngine(candidate)?.let { return it }
            val fields=fieldsOf(candidate,ENGINE)
            if(fields.size==1)return fields.single()
            // No lazy initialization, even when the direct field is empty.
            return null
        }
        return null
    }
    fun knownPage(type: Class<*>?): Page = when {
        NativeMetadataAccess.extendsType(type, SERIES) -> Page.SERIES
        NativeMetadataAccess.extendsType(type, MAIN) -> Page.FEED
        else -> Page.UNKNOWN
    }
    /** Dedicated playback surface; not a normal series/detail page. Keep
     * mini-player and series navigation policies scoped to their old roles. */
    fun isLandscapePage(type:Class<*>?)=NativeMetadataAccess.extendsType(type,
        "com.dragon.read.component.shortvideo.impl.fullscreen.ShortSeriesLandActivity")
    fun isAlbumDetail(type:Class<*>?)=NativeMetadataAccess.extendsType(type,ALBUM_DETAIL)
    fun playerHost(activity:Activity,engine:Any):android.widget.FrameLayout? {
        if(NativePlaybackSession.currentFor(activity)!==engine)return null
        val host=PageMiniPresentation.originalHost(activity,engine)
            ?: NativeHostContractResolver.existingHost(NativeHostContractResolver.observedWrapper(engine),engine)
        return host?.takeIf { it.rootView===activity.window.decorView }
    }
    fun page(activity: Activity?, engine: Any? = null): Page {
        if (activity == null || activity.isDestroyed || activity.isFinishing) return Page.UNKNOWN
        val known = knownPage(activity.javaClass)
        if (known != Page.UNKNOWN) return known
        if (Looper.myLooper() != Looper.getMainLooper() || engine == null) return Page.UNKNOWN
        if(isAlbumDetail(activity.javaClass) && playerHost(activity,engine)!=null)return Page.SERIES
        val id = NativePlaybackSession.videoId(engine) ?: return Page.UNKNOWN
        val matching = NativeMetadataAccess.episodeFragments(activity).filter { f ->
            if (NativeMetadataAccess.call(f, "isHidden") == true ||
                !(NativeMetadataAccess.call(f, "isVisible") == true ||
                    NativeMetadataAccess.call(f, "isResumed") == true)) return@filter false
            val list = NativeMetadataAccess.call(f, "getDataList") as? List<*> ?: return@filter false
            val pos = (NativeMetadataAccess.call(f, "getCurrentPosition") as? Number)?.toInt()
                ?: return@filter false
            if (list.size !in 1..5000 || pos !in list.indices) return@filter false
            NativeMetadataAccess.video(list[pos])?.let(::modelId) == id
        }
        return if (matching.size == 1) Page.SERIES else Page.UNKNOWN
    }
}

/** Circuit breaker for module-owned callbacks, never native chain.proceed(). */
internal object FeatureFaultGuard {
    private data class Failure(val count: Int, val retryAt: Long)
    private val failures = HashMap<String, Failure>()
    @Synchronized fun available(name: String): Boolean {
        val failure = failures[name] ?: return true
        if (failure.count < 3) return true
        if (android.os.SystemClock.elapsedRealtime() < failure.retryAt) return false
        failures.remove(name)
        FeatureTrace.route(name,Stage.RECOVERED,"cooldown complete")
        LogUtil.info("功能隔离: $name 冷却结束，重新检测")
        return true
    }
    @Synchronized private fun success(name: String) { failures.remove(name) }
    @Synchronized private fun failure(name: String, error: Throwable) {
        val count = (failures[name]?.count ?: 0) + 1
        failures[name] = Failure(count, android.os.SystemClock.elapsedRealtime() + 60_000L)
        FeatureTrace.route(name,if(count>=3)Stage.ISOLATED else Stage.ERROR,error.javaClass.name)
        LogUtil.warn("功能隔离: $name failures=$count disabled=" + (count >= 3) +
            " error=" + error.javaClass.name + ": " + error.message)
    }
    fun run(name: String, block: () -> Unit) {
        if (!available(name)) return
        try { block(); success(name) } catch (error: Exception) { failure(name, error) }
        catch (error: LinkageError) { failure(name, error) }
    }
    fun test(name: String, block: () -> Boolean): Boolean {
        if (!available(name)) return false
        return try { block().also { success(name) } } catch (error: Exception) { failure(name, error); false }
        catch (error: LinkageError) { failure(name, error); false }
    }
    /** Only wrap module-owned preparation. Never retry or swallow chain.proceed(). */
    fun <T:Any> prepare(name:String,block:()->T?):T? {
        if(!available(name))return null
        return try { block().also { success(name) } }
        catch(error:Exception) { failure(name,error);null }
        catch(error:LinkageError) { failure(name,error);null }
    }
    @Synchronized fun reset() { failures.clear() }
}
