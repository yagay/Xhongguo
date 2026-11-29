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
        val holder:Field,val bind:Method,val nativeView:Method)
    private val cache=java.util.WeakHashMap<ClassLoader,WeakReference<Contract>>()
    @Synchronized fun resolve(loader:ClassLoader):Contract? {
        cache[loader]?.get()?.let { return it }
        val contract=runCatching {
            val handler=Class.forName(HANDLER,false,loader)
            val engine=Class.forName(NativeHookContract.ENGINE,false,loader)
            fun wrapperInterface(t:Class<*>):Boolean {
                if(!t.isInterface)return false
                fun method(name:String,result:Class<*>)=t.methods.any { it.name==name &&
                    it.returnType==result && it.parameterCount==0 && !Modifier.isStatic(it.modifiers) }
                return method("pause",Void.TYPE) && method("resume",Void.TYPE) && method("getTTVideoEngine",engine) &&
                    t.methods.any { it.name=="getSurfaceHolder" && it.parameterCount==0 && it.returnType.isInterface }
            }
            val iface=handler.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
                .map { it.type }.distinct().filter(::wrapperInterface).single()
            val holder=iface.methods.single { it.name=="getSurfaceHolder" && it.parameterCount==0 }.returnType
            val impl=handler.declaredMethods.filter { m->m.parameterCount==0 && m.returnType!=iface &&
                iface.isAssignableFrom(m.returnType) && !m.returnType.isInterface &&
                !Modifier.isStatic(m.modifiers) && !m.isBridge && !m.isSynthetic }.map { it.returnType }.distinct().single()
            val fields=impl.declaredFields
            val ef=ContractResolver.typedField(impl,engine) ?: error("engine field ambiguous")
            val hf=ContractResolver.typedField(impl,FrameLayout::class.java) ?: error("host field ambiguous")
            val sf=ContractResolver.typedField(impl,holder) ?: error("holder field ambiguous")
            val bool=Boolean::class.javaPrimitiveType!!
            val params=listOf(FrameLayout::class.java,holder,bool,bool,bool,java.lang.Integer::class.java)
            val signature=iface.methods.single { it.returnType==Void.TYPE && it.parameterTypes.toList()==params }
            val bind=impl.getDeclaredMethod(signature.name,*params.toTypedArray()).apply {
                require(returnType==Void.TYPE && !Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers))
                isAccessible=true
            }
            val view=holder.getMethod("getView").apply { require(returnType==View::class.java && parameterCount==0) }
            require(holder.getMethod("isSurfaceAvailable").returnType==bool &&
                holder.getMethod("setVideoSize",Integer.TYPE,Integer.TYPE).returnType==Void.TYPE)
            Contract(impl,ef,hf,sf,bind,view)
        }.getOrNull()
        if(contract!=null)cache[loader]=WeakReference(contract)
        return contract
    }
    private data class Observed(val wrapper:WeakReference<Any>,val engine:WeakReference<Any>,
        val host:WeakReference<FrameLayout>,val videoId:String?)
    private var observed:Observed?=null
    /** Only return an actually observed and still bound native wrapper.
     * Never construct a player or invoke a lazy getter to recover one. */
    fun observedWrapper(engine:Any):Any? {
        val record=observed ?: return null
        if(record.engine.get()!==engine || record.videoId!=PlaybackSdkContract.videoId(engine))return null
        val wrapper=record.wrapper.get() ?: return null
        val host=record.host.get() ?: return null
        val c=resolve(wrapper.javaClass.classLoader ?: return null) ?: return null
        return runCatching {
            wrapper.takeIf { c.engine.get(it)===engine && c.host.get(it)===host }
        }.getOrNull()
    }
    fun existingEngine(value:Any):Any? {
        val loader=value.javaClass.classLoader ?: return null
        val c=resolve(loader) ?: return null
        if(!c.wrapper.isInstance(value))return null
        return runCatching { c.engine.get(value) }.getOrNull()
    }
    fun installObserver(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val c=resolve(loader) ?: return
        audit.attempt("dynamic-native-host-observe",c.bind.toGenericString()) {
            module.hook(c.bind).setId("xh_dynamic_native_host_observe").setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain->
                    val result=chain.proceed()
                    if(Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run("dynamic-native-host-observe") {
                        val wrapper=chain.thisObject ?: return@run
                        val host=chain.getArg(0) as? FrameLayout ?: return@run
                        val engine=c.engine.get(wrapper) ?: return@run
                        if(c.host.get(wrapper)!==host || !NativePlaybackSession.isEngine(engine))return@run
                        val surfaceHolder=c.holder.get(wrapper) ?: return@run
                        val renderer=c.nativeView.invoke(surfaceHolder) as? View ?: return@run
                        var parent:View?=renderer
                        while(parent!=null && parent!==host)parent=parent.parent as? View
                        if(parent!==host)return@run
                        val id=PlaybackSdkContract.videoId(engine)
                        if(observed?.engine?.get()!==engine || observed?.host?.get()!==host || observed?.videoId!=id) {
                            observed=Observed(WeakReference(wrapper),WeakReference(engine),WeakReference(host),id)
                            LogUtil.incr("dynamicNativeHostObserved")
                            LogUtil.info("原生宿主动态验证: wrapper="+c.wrapper.name+" host="+host.javaClass.name+" renderer="+renderer.javaClass.name)
                        }
                    }
                    result
                })
        }
        LogUtil.info("原生宿主动态签名: "+c.bind.toGenericString()+"；仅观察实际宿主绑定，未启用未验证的 Surface 迁移")
    }
}
