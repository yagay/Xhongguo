package com.yagay.xhongguo.hooks

import android.view.GestureDetector
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method

/**
 * Listener registration is the early discovery boundary. Observe the stable
 * host layout setter, the anchored listener base, and framework detector
 * registration. Never consume framework touch events or replace a listener.
 * Only the same semantic callback contract used by DEX can install a hook.
 */
internal object NativeDoubleTapBootstrap {
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,bind:(Method,String)->Boolean) {
        val setters=NativeDoubleTapContract.registrationMethods(loader)
        val base=setters.map { it.parameterTypes[0] }.distinct().singleOrNull()
        val inspected=java.util.concurrent.ConcurrentHashMap.newKeySet<Class<*>>()
        fun observe(value:Any?,source:String) {
            val type=value?.javaClass ?: return
            if(type.classLoader!==loader || inspected.contains(type))return
            FeatureFaultGuard.run("video-double-tap-bootstrap") {
                val parent=type.superclass?.name.orEmpty()
                if(!NativeDoubleTapContract.runtimeCandidate(DexSignatureIndex.Shape(type.name,parent,emptyList()),base?.name)) {
                    inspected.add(type);return@run
                }
                val methods=NativeDoubleTapContract.resolveDiscovered(loader,type.name)
                if(methods.isEmpty()) { inspected.add(type);return@run }
                // Keep a failed registration retryable at the next real
                // listener attachment, or through the background DEX port.
                val success=methods.map { bind(it,source) }.all { it }
                if(success)inspected.add(type)
            }
        }
        var anchors=0
        for((index,setter) in setters.sortedBy { it.toGenericString() }.withIndex()) {
            if(registrar.exact(setter,"video-double-tap-bootstrap-layout","xhDoubleTapLayout_"+index) { chain->
                val listener=chain.getArg(0)
                VideoDoubleTapDispatch.rememberLayout(listener,chain.thisObject as? android.view.View)
                observe(listener,"layout-listener")
                chain.proceed()
            })anchors++
        }
        if(base!=null) {
            for((index,ctor) in base.declaredConstructors.sortedBy { it.toGenericString() }.withIndex()) {
                if(registrar.exact(ctor,"video-double-tap-bootstrap-base","xhDoubleTapBase_"+index) { chain->
                    // The actual subclass is available at base construction;
                    // inspect its type, never its uninitialized field values.
                    val result=chain.proceed()
                    observe(chain.thisObject,"listener-constructor")
                    result
                })anchors++
            }
        }
        // A SimpleOnGestureListener may belong to the native layout itself,
        // rather than the adapter base. Inspect it before the detector stores
        // it. Framework observers do not change any native argument or result.
        val detector=GestureDetector::class.java
        for((index,ctor) in detector.declaredConstructors.sortedBy { it.toGenericString() }.withIndex()) {
            val slots=ctor.parameterTypes.indices.filter { ctor.parameterTypes[it]==GestureDetector.OnGestureListener::class.java }
            val slot=slots.singleOrNull() ?: continue
            if(registrar.exact(ctor,"video-double-tap-bootstrap-detector","xhDoubleTapDetector_"+index) { chain->
                observe(chain.getArg(slot),"detector-constructor")
                chain.proceed()
            })anchors++
        }
        val setDouble=runCatching {
            detector.getDeclaredMethod("setOnDoubleTapListener",GestureDetector.OnDoubleTapListener::class.java)
        }.getOrNull()
        if(setDouble!=null && registrar.exact(setDouble,"video-double-tap-bootstrap-detector","xhDoubleTapDetectorListener") { chain->
            observe(chain.getArg(0),"detector-listener")
            chain.proceed()
        })anchors++
        // Resolve any directly declared callback on the semantically unique base.
        if(base!=null)NativeDoubleTapContract.resolveDiscovered(loader,base.name).forEach { bind(it,"layout-base") }
        LogUtil.info("视频双击: early listener anchors=$anchors layoutSetters="+setters.size+
            " base="+(base!=null)+"; DEX supplemental")
    }
}
