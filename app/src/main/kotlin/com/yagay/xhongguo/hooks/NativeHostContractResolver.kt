package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Native wrapper discovery across APK versions, read-only. The semantic
 * PlayerHandlerExt anchor gives interface and concrete types without invoking
 * its getters. Never create a player or move a Surface based on this shape. */
internal object NativeHostContractResolver {
    private const val HANDLER="com.dragon.read.component.shortvideo.impl.v2.view.adapter.PlayerHandlerExt"
    data class Contract(val wrapper:Class<*>,val engine:Field,val host:Field,
        val holder:Field,val bind:Method,val nativeView:Method,
        val wrapperInterface:Class<*>,val interfaceBind:Method) {
        fun engineRead(fallback:Method?=null)=NativeHostRead(engine,fallback)
        fun hostRead(fallback:Method?=null)=NativeHostRead(host,fallback)
    }
    // Small process-local cache avoids repeating discovery after GC. The
    // native hook registration already keeps these host classes alive.
    private val key=NativeContractRegistry.Key("host",Contract::class.java)
    @Synchronized fun resolve(loader:ClassLoader):Contract? {
        NativeContractRegistry.get(loader,key)?.let { return it }
        val contract=runCatching {
            val handler=Class.forName(HANDLER,false,loader)
            val engine=Class.forName(NativeHookContract.ENGINE,false,loader)
            fun wrapperInterface(t:Class<*>):Boolean {
                if(!t.isInterface)return false
                val methods=ClassMemberIndex.publicMethods(t)
                fun method(name:String,result:Class<*>)=methods.any { it.name==name &&
                    it.returnType==result && it.parameterCount==0 && !Modifier.isStatic(it.modifiers) }
                return method("pause",Void.TYPE) && method("resume",Void.TYPE) &&
                    method("isPlaying",Boolean::class.javaPrimitiveType!!) &&
                    method("getDuration",Integer.TYPE) &&
                    methods.any { it.returnType==engine && it.parameterCount==0 &&
                        !Modifier.isStatic(it.modifiers) } &&
                    methods.any { it.name=="getSurfaceHolder" && it.parameterCount==0 && it.returnType.isInterface }
            }
            val iface=ClassMemberIndex.fields(handler).filterNot { Modifier.isStatic(it.modifiers) }
                .map { it.type }.distinct().filter(::wrapperInterface).single()
            val interfaceMethods=ClassMemberIndex.publicMethods(iface)
            val holder=interfaceMethods.single { it.name=="getSurfaceHolder" && it.parameterCount==0 }.returnType
            val impl=ClassMemberIndex.declaredMethods(handler).filter { m->m.parameterCount==0 && m.returnType!=iface &&
                iface.isAssignableFrom(m.returnType) && !m.returnType.isInterface &&
                !Modifier.isStatic(m.modifiers) && !m.isBridge && !m.isSynthetic }.map { it.returnType }.distinct().single()
            val ef=ContractResolver.typedField(impl,engine) ?: error("engine field ambiguous")
            val hf=ContractResolver.typedField(impl,FrameLayout::class.java) ?: error("host field ambiguous")
            val sf=ContractResolver.typedField(impl,holder) ?: error("holder field ambiguous")
            val bool=Boolean::class.javaPrimitiveType!!
            val params=listOf(FrameLayout::class.java,holder,bool,bool,bool,java.lang.Integer::class.java)
            val signature=interfaceMethods.single { it.returnType==Void.TYPE && it.parameterTypes.toList()==params }
            val bind=impl.getDeclaredMethod(signature.name,*params.toTypedArray()).apply {
                require(returnType==Void.TYPE && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers))
                isAccessible=true
            }
            val view=holder.getMethod("getView").apply { require(returnType==View::class.java && parameterCount==0) }
            require(holder.getMethod("isSurfaceAvailable").returnType==bool &&
                holder.getMethod("setVideoSize",Integer.TYPE,Integer.TYPE).returnType==Void.TYPE)
            Contract(impl,ef,hf,sf,bind,view,iface,signature.apply { isAccessible=true })
        }.getOrNull()
        if(contract!=null)NativeContractRegistry.put(loader,key,contract)
        return contract
    }
    fun engineRead(loader:ClassLoader,fallback:Method?=null)=
        resolve(loader)?.engineRead(fallback) ?: NativeHostRead(null,fallback)
    fun hostRead(loader:ClassLoader,fallback:Method?=null)=
        resolve(loader)?.hostRead(fallback) ?: NativeHostRead(null,fallback)
    private data class Observed(val wrapper:WeakReference<Any>,val engine:WeakReference<Any>,
        val host:WeakReference<FrameLayout>,val videoId:String?)
    // Preloading can bind several wrappers before the actual video renders.
    // Keep weak records per decoder instead of a global last-bound wrapper.
    private val observed=java.util.WeakHashMap<Any,Observed>()
    private val main=android.os.Handler(Looper.getMainLooper())
    private fun remember(c:Contract,wrapper:Any,expected:Any?=null) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val engine=c.engine.get(wrapper) ?: return
        if(expected!=null && expected!==engine)return
        if(!NativePlaybackSession.isEngine(engine))return
        val host=c.host.get(wrapper) as? FrameLayout ?: return
        val holder=c.holder.get(wrapper) ?: return
        val renderer=c.nativeView.invoke(holder) as? View ?: return
        var parent:View?=renderer
        while(parent!=null && parent!==host)parent=parent.parent as? View
        if(parent!==host)return
        val id=PlaybackSdkContract.videoId(engine)
        val old=observed[engine]
        if(old?.wrapper?.get()!==wrapper || old?.host?.get()!==host || old?.videoId!=id) {
            observed[engine]=Observed(WeakReference(wrapper),WeakReference(engine),WeakReference(host),id)
            LogUtil.incr("dynamicNativeHostObserved")
            LogUtil.info("原生宿主动态验证: wrapper="+c.wrapper.name+" host="+host.javaClass.name+" renderer="+renderer.javaClass.name)
        }
    }
    /** Only return an actually observed and still bound native wrapper.
     * Never construct a player or invoke a lazy getter to recover one. */
    fun observedWrapper(engine:Any):Any? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        val record=observed[engine] ?: return null
        if(record.engine.get()!==engine || record.videoId!=PlaybackSdkContract.videoId(engine))return null
        val wrapper=record.wrapper.get() ?: return null
        val host=record.host.get() ?: return null
        val c=resolve(wrapper.javaClass.classLoader ?: return null) ?: return null
        return runCatching {
            wrapper.takeIf { c.engine.get(it)===engine && c.host.get(it)===host }
        }.getOrNull()
    }
    fun existingHost(value:Any?,engine:Any):FrameLayout? {
        if(value==null || Looper.myLooper()!=Looper.getMainLooper())return null
        val c=resolve(value.javaClass.classLoader ?: return null) ?: return null
        if(!c.wrapper.isInstance(value))return null
        return runCatching {
            if(c.engine.get(value)!==engine)null else c.host.get(value) as? FrameLayout
        }.getOrNull()
    }
    fun existingEngine(value:Any):Any? {
        val loader=value.javaClass.classLoader ?: return null
        val c=resolve(loader) ?: return null
        if(!c.wrapper.isInstance(value))return null
        return runCatching { c.engine.get(value) }.getOrNull()
    }
    // Shared with the metadata hook only when the same native signature was
    // successfully registered. Host observation does not depend on model fields.
    fun observeRender(wrapper:Any,engine:Any) {
        val c=resolve(wrapper.javaClass.classLoader ?: return) ?: return
        if(!c.wrapper.isInstance(wrapper))return
        val work=Runnable {
            FeatureFaultGuard.run("dynamic-native-host-render") { remember(c,wrapper,engine) }
        }
        if(Looper.myLooper()==Looper.getMainLooper())work.run() else main.post(work)
    }
    fun installObserver(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val c=resolve(loader) ?: return
        audit.observers.observe(module,c.bind,"dynamic-native-host-observe") { chain->
            val wrapper=chain.thisObject
            val host=chain.getArg(0) as? FrameLayout
            if(wrapper==null || host==null)null else ({
                if(Looper.myLooper()==Looper.getMainLooper() && c.host.get(wrapper)===host)remember(c,wrapper)
            })
        }
        runCatching {
            val render=c.wrapper.getDeclaredMethod("onRenderStart",c.engine.type)
            require(render.returnType==Void.TYPE && !Modifier.isStatic(render.modifiers))
            audit.observers.observe(module,render,"dynamic-native-host-render") { chain->
                val w=chain.thisObject;val engine=chain.getArg(0)
                if(w==null || engine==null)null else ({ observeRender(w,engine) })
            }
        }.onFailure { LogUtil.warn("原生首帧宿主观察未绑定 "+it.javaClass.simpleName) }
        LogUtil.info("原生宿主动态签名: "+c.bind.toGenericString()+"；仅观察实际宿主绑定，未启用未验证的 Surface 迁移")
    }
}
