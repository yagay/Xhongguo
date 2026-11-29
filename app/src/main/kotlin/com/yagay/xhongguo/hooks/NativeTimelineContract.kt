package com.yagay.xhongguo.hooks

import android.graphics.Canvas
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Single native SDK adapter. Stable owner, concrete signatures, runtime
 * length verification. Never hook the framework's global View.onDraw. */
internal object NativeTimelineContract {
    private const val SDK="com.dragon.read.component.seriessdk.ui.progressbarlayer.SSSeekBarFixed"
    private const val SERIES="com.dragon.read.component.seriessdk.ui.progressbarlayer.SeriesProhibitVerticalScrollSeekBar"
    private var type:Class<*>?=null
    private var length:Method?=null
    private var installed=false
    private val observed=mutableSetOf<String>()
    private fun evidence(route:String,v:View) {
        val key=route+":"+v.javaClass.name
        if(observed.add(key))FeatureTrace.feature("timeline_enabled",Stage.TRIGGERED,v.javaClass.name,route)
    }
    private val eligible=java.util.WeakHashMap<Class<*>,Boolean>()
    fun supports(v:View):Boolean {
        val base=type ?: return false
        if(length==null || !base.isInstance(v))return false
        return eligible.getOrPut(v.javaClass) {
            // Verified subclass inherits draw and measure; unknown overrides
            // may change geometry or draw after the base callback.
            var c:Class<*>?=v.javaClass
            var ok=true
            while(c!=null && c!=base) {
                val owner=c
                if(owner.declaredMethods.any { m->
                    (m.name=="onDraw" && m.parameterTypes.toList()==listOf(Canvas::class.java)) ||
                    (m.name=="onMeasure" && m.parameterTypes.toList()==listOf(Integer.TYPE,Integer.TYPE)) ||
                    (owner.name!=SERIES && m.name=="onTouchEvent" &&
                        m.parameterTypes.toList()==listOf(android.view.MotionEvent::class.java))
                })ok=false
                c=owner.superclass
            }
            ok && c==base
        }
    }
    fun measuredLength(v:View):Float?=runCatching {
        if(!supports(v))return@runCatching null
        (length?.invoke(v) as? Number)?.toFloat()?.takeIf { it.isFinite() && it>0 }
    }.getOrNull()
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        if(installed)return
        try {
            val owner=Class.forName(SDK,false,loader)
            require(View::class.java.isAssignableFrom(owner))
            fun method(name:String,vararg params:Class<*>):Method =
                owner.getDeclaredMethod(name,*params).apply {
                    require(!Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers) &&
                        !isSynthetic && !isBridge)
                }
            val draw=method("onDraw",Canvas::class.java)
            val measure=method("onMeasure",Integer.TYPE,Integer.TYPE)
            val touch=method("onTouchEvent",android.view.MotionEvent::class.java)
            val track=method("getProgressLength")
            require(draw.returnType==Void.TYPE && measure.returnType==Void.TYPE &&
                touch.returnType==Boolean::class.javaPrimitiveType && track.returnType==Float::class.javaPrimitiveType)
            type=owner;length=track
            val measured=audit.attempt("timeline.measure",measure.toGenericString()) {
                module.hook(measure).setId("xh_timeline_v4_measure")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->
                        val result=chain.proceed()
                        if(Looper.myLooper()==Looper.getMainLooper()) {
                            val v=chain.thisObject as? View
                            if(v!=null) { evidence("timeline.measure",v);TimelineController.onMeasured(v) }
                        }
                        result
                    })
            }
            installed=audit.attempt("timeline.contract",draw.toGenericString()) {
                module.hook(draw).setId("xh_timeline_v4_draw")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->
                        // Original always executes once. Module code is isolated
                        // and never wraps or retries the official draw.
                        val result=chain.proceed()
                        if(Looper.myLooper()==Looper.getMainLooper()) {
                            val v=chain.thisObject as? View
                            val canvas=chain.getArg(0) as? Canvas
                            if(v!=null && canvas!=null) { evidence("timeline.native-draw",v);TimelineController.onNativeDraw(v) }
                        }
                        result
                    })
            }
            FeatureTrace.feature("timeline_enabled",if(installed && measured)Stage.MATCHED else Stage.OBSERVED,
                "SDK signatures validated; native callbacks are observations, not rendering dependencies","timeline.contract")
        }catch(e:Exception) {
            FeatureTrace.feature("timeline_enabled",Stage.MISSING,e.javaClass.name,"timeline.contract")
        }catch(e:LinkageError) {
            FeatureTrace.feature("timeline_enabled",Stage.MISSING,e.javaClass.name,"timeline.contract")
        }
    }
}
