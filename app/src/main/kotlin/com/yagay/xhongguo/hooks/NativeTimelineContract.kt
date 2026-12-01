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
import android.view.MotionEvent

/** One non-framework draw and measure pair, with a validated native track length. */
internal object NativeTimelineContract {
    const val ROUTE="native-timeline-track"
    private const val SDK="com.dragon.read.component.seriessdk.ui.progressbarlayer.SSSeekBarFixed"
    private const val SERIES="com.dragon.read.component.seriessdk.ui.progressbarlayer.SeriesProhibitVerticalScrollSeekBar"
    data class Match(val owner:String,val field:String) {
        fun encode()="$owner|$field"
        companion object {
            fun decode(raw:String):Match? {
                val parts=raw.split('|')
                if(parts.size!=2 || parts.any { it.isBlank() || it.length>512 })return null
                return Match(parts[0],parts[1])
            }
        }
    }
    private data class Binding(val owner:Class<*>,val draw:Method,val measure:Method,val length:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    private var registered:Binding?=null
    @Volatile private var active:Binding?=null
    private fun resolve(owner:Class<*>):Binding {
        require(View::class.java.isAssignableFrom(owner) && owner!=View::class.java)
        val draw=NativeMethodRole.concrete(owner,"onDraw",Void.TYPE,Canvas::class.java)
        val measure=NativeMethodRole.concrete(owner,"onMeasure",Void.TYPE,Integer.TYPE,Integer.TYPE)
        NativeMethodRole.concrete(owner,"onTouchEvent",java.lang.Boolean.TYPE,MotionEvent::class.java)
        val track=NativeMethodRole.concrete(owner,"getProgressLength",java.lang.Float.TYPE)
        return Binding(owner,draw,measure,track)
    }
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching {
            val owner=Class.forName(match.owner,false,loader)
            val field=owner.getDeclaredField(match.field)
            require(field.type==java.lang.Float.TYPE && !Modifier.isStatic(field.modifiers) && !field.isSynthetic)
            resolve(owner)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,binding)
    }
    private val observed=mutableSetOf<String>()
    private fun evidence(route:String,v:View) {
        val key=route+":"+v.javaClass.name
        if(observed.add(key))FeatureTrace.feature("timeline_enabled",Stage.TRIGGERED,v.javaClass.name,route)
    }
    private val eligible=java.util.WeakHashMap<Class<*>,Boolean>()
    @Synchronized fun supports(v:View):Boolean {
        val base=active?.owner ?: return false
        if(!base.isInstance(v))return false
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
        (active?.length?.invoke(v) as? Number)?.toFloat()?.takeIf { it.isFinite() && it>0 }
    }.getOrNull()
    @Synchronized fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        if(active!=null)return
        try {
            val binding=registered ?: NativeContractRegistry.get(loader,key)
                ?: resolve(Class.forName(SDK,false,loader))
            val draw=binding.draw
            val measure=binding.measure
            val measured=audit.attempt("timeline.measure",measure.toGenericString()) {
                NativeHookRegistrar.install(module,measure,"xh_timeline_v4_measure",Hooker { chain->
                        val result=chain.proceed()
                        if(Looper.myLooper()==Looper.getMainLooper()) {
                            val v=chain.thisObject as? View
                            if(v!=null) { evidence("timeline.measure",v);TimelineController.onMeasured(v) }
                        }
                        result
                    })
            }
            val drawn=audit.attempt("timeline.contract",draw.toGenericString()) {
                NativeHookRegistrar.install(module,draw,"xh_timeline_v4_draw",Hooker { chain->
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
            if(drawn || measured)registered=binding
            if(drawn && measured)active=binding
            FeatureTrace.feature("timeline_enabled",if(active!=null)Stage.MATCHED else Stage.OBSERVED,
                "SDK signatures validated; native callbacks are observations, not rendering dependencies","timeline.contract")
        }catch(e:Exception) {
            FeatureTrace.feature("timeline_enabled",Stage.MISSING,e.javaClass.name,"timeline.contract")
        }catch(e:LinkageError) {
            FeatureTrace.feature("timeline_enabled",Stage.MISSING,e.javaClass.name,"timeline.contract")
        }
    }
}
