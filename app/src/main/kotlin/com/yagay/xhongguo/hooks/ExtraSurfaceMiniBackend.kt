package com.yagay.xhongguo.hooks

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method

/** The native TextureRender handoff proves its option and extra output index.
 * This experimental display path never changes the engine's primary holder.
 * Native handoff always wins; do not replace its draw listener. */
internal object ExtraSurfaceMiniBackend {
    data class OutputRole(val option:Int,val index:Int) {
        fun encode()="$option|$index"
        companion object {
            fun decode(value:String):OutputRole? {
                val parts=value.split('|')
                if(parts.size!=2)return null
                val option=parts[0].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                val index=parts[1].toIntOrNull()?.takeIf { it in 1..255 } ?: return null
                return OutputRole(option,index)
            }
        }
    }
    private val outputRole=NativeContractRegistry.Key("extra-surface-output",OutputRole::class.java)
    fun accept(loader:ClassLoader,role:OutputRole):Boolean {
        NativeContractRegistry.put(loader,outputRole,role)
        return true
    }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val internal = ThreadLocal<Boolean>()
    private val foreign = WeakIdentityStore<Any,ExtraOutputClaims>()
    private data class Contract(val role:OutputRole,val texture:Method,val output:Method,val option:Method,
        val handler:Method,val primary:Method)
    @Volatile private var contract:Contract?=null
    private var active:Lease?=null
    private var retiring:Lease?=null

    @Synchronized fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        if(contract!=null)return
        val role=NativeContractRegistry.get(loader,outputRole) ?: return
        runCatching {
            val engine=Class.forName(NativeHookContract.ENGINE,false,loader)
            val surface=Class.forName("com.ss.texturerender.VideoSurface",false,loader)
            val c=Contract(role,engine.getMethod("getTextureSurface"),surface.getMethod("setExtraRenderSurface",Surface::class.java,Integer.TYPE),
                surface.getMethod("setIntOption",Integer.TYPE,Integer.TYPE),surface.getMethod("getRenderhandler"),
                surface.getMethod("getRenderSurface"))
            require(c.texture.returnType==surface && c.output.returnType==Void.TYPE &&
                c.option.returnType==Void.TYPE && c.handler.returnType==Handler::class.java &&
                c.primary.returnType==Surface::class.java)
            val option=audit.attempt("mini-extra-native-option",c.option.toGenericString()) {
                module.hook(c.option).setId("xh_mini_extra_native_option")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                        val s=chain.thisObject
                        val key=chain.getArg(0) as? Int
                        val value=chain.getArg(1) as? Int
                        if(internal.get()==true || s==null || key!=role.option || value==null)chain.proceed()
                        else nativeCommand(s,ExtraOutputClaims.OPTION,value!=0) { chain.proceed() }
                    })
            }
            val output=audit.attempt("mini-extra-native-output",c.output.toGenericString()) {
                module.hook(c.output).setId("xh_mini_extra_native_output")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                        val s=chain.thisObject
                        val index=chain.getArg(1) as? Int
                        if(internal.get()==true || s==null || index==null)chain.proceed()
                        else nativeCommand(s,ExtraOutputClaims.output(index),chain.getArg(0)!=null) { chain.proceed() }
                    })
            }
            if(option && output)contract=c
            LogUtil.info("官方额外渲染合同 option=$option output=$output")
        }.onFailure { LogUtil.warn("额外渲染合同不可用 "+it.javaClass.simpleName) }
    }

    private fun own(block:()->Unit) {
        val old=internal.get()
        internal.set(true)
        try { block() } finally { if(old==null)internal.remove() else internal.set(old) }
    }

    /** Option 141 and each output are independent native claims.
     * A failed or in-flight clear never authorizes an overlay, and an older
     * completion cannot erase a newer official command. */
    private fun nativeCommand(surface:Any,channel:Long,busy:Boolean,proceed:()->Any?):Any? {
        val claims:ExtraOutputClaims
        val ticket:ExtraOutputClaims.Ticket
        synchronized(lock) {
            claims=foreign[surface] ?: ExtraOutputClaims().also { foreign[surface]=it }
            ticket=claims.begin(channel,busy)
            val l=active?.takeIf { it.renderer===surface }
            if(l!=null && !l.displaced) {
                l.displaced=true
                if(l.started)runCatching { own { l.disable() } }
                    .onFailure { LogUtil.warn("额外渲染原生接管前关闭失败 "+it.javaClass.simpleName) }
                main.post { l.fail("native-handoff") }
            }
        }
        var completed=false
        try {
            return proceed().also { completed=true }
        } finally {
            synchronized(lock) {
                claims.finish(ticket,completed)
                if(!claims.busy() && foreign[surface]===claims)foreign.remove(surface)
            }
        }
    }

    fun prepare(engine:Any,current:()->Boolean,ready:()->Unit,failed:(String)->Unit):Lease? {
        val c=contract ?: run { LogUtil.info("额外渲染跳过 reason=contract-unavailable");return null }
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        return runCatching {
            val s=c.texture.invoke(engine) as? Surface ?: run { LogUtil.info("额外渲染跳过 reason=no-texture-surface");return@runCatching null }
            if(!s.isValid || (c.primary.invoke(s) as? Surface)?.isValid!=true) { LogUtil.info("额外渲染跳过 reason=primary-invalid");return@runCatching null }
            val handler=c.handler.invoke(s) as? Handler ?: run { LogUtil.info("额外渲染跳过 reason=no-render-handler");return@runCatching null }
            synchronized(lock) {
                if(active!=null || retiring!=null || foreign[s]?.busy()==true) { LogUtil.info("额外渲染跳过 reason=occupied-or-retiring");return@runCatching null }
                Lease(c,engine,s,handler,current,ready,failed).also { active=it }
            }
        }.onFailure { LogUtil.warn("额外渲染准备失败 "+it.javaClass.simpleName) }.getOrNull()
    }

    internal class Lease internal constructor(private val contractValue:Any,private val engine:Any,
        val renderer:Surface,private val render:Handler,private val current:()->Boolean,
        private val ready:()->Unit,private val failed:(String)->Unit):TextureView.SurfaceTextureListener {
        private val c0 get()=contractValue as Contract
        private var view:TextureView?=null
        private var surface:Surface?=null
        private var retained:SurfaceTexture?=null
        @Volatile private var closed=false
        @Volatile private var finished=false
        @Volatile var displaced=false
        @Volatile var started=false
        private var drawn=false
        private var lastFrame=0L
        private var failureSent=false
        private var watchdog:Runnable?=null
        private val afterClose=ArrayList<()->Unit>()
        fun disable() { c0.option.invoke(renderer,c0.role.option,0) }
        fun mount(host:FrameLayout):Boolean {
            if(closed || view!=null)return false
            val v=TextureView(host.context)
            view=v
            v.surfaceTextureListener=this
            host.addView(v,FrameLayout.LayoutParams(-1,-1))
            val check=object:Runnable {
                override fun run() {
                    if(closed)return
                    val valid=runCatching { current() && c0.texture.invoke(engine)===renderer &&
                        renderer.isValid && (c0.primary.invoke(renderer) as? Surface)?.isValid==true }.getOrDefault(false)
                    val timedOut=NativePlaybackSession.playing(engine) &&
                        android.os.SystemClock.uptimeMillis()-lastFrame>2200L
                    if(!valid || displaced || !drawn || timedOut)fail(if(displaced)"native-handoff" else "extra-frame-timeout")
                    else main.postDelayed(this,1000L)
                }
            }
            watchdog=check
            main.postDelayed(check,2200L)
            return true
        }
        override fun onSurfaceTextureAvailable(texture:SurfaceTexture,width:Int,height:Int) {
            if(closed || displaced || !current()) { main.post { fail("extra-stale") };return }
            val target=Surface(texture)
            surface=target
            val ok=runCatching {
                synchronized(lock) {
                    require(active===this && foreign[renderer]?.busy()!=true && !displaced)
                    own {
                        started=true
                        c0.option.invoke(renderer,c0.role.option,1)
                        c0.output.invoke(renderer,target,c0.role.index)
                    }
                }
            }.isSuccess
            if(!ok)main.post { fail("extra-bind-failed") }
        }
        override fun onSurfaceTextureSizeChanged(texture:SurfaceTexture,width:Int,height:Int)=Unit
        override fun onSurfaceTextureUpdated(texture:SurfaceTexture) {
            if(closed || displaced || !current())return
            lastFrame=android.os.SystemClock.uptimeMillis()
            if(!drawn) {
                drawn=true
                LogUtil.info("额外渲染首帧成功，原生宿主未迁移")
                ready()
            }
        }
        override fun onSurfaceTextureDestroyed(texture:SurfaceTexture):Boolean {
            if(finished)return true
            retained=texture
            if(!closed)main.post { fail("extra-view-destroyed") }
            return false
        }
        fun fail(reason:String) {
            if(closed || failureSent)return
            failureSent=true
            failed(reason)
        }
        /** Disable first; keep the SurfaceTexture until the render handler
         * processes the disable command. No primary Surface is changed. */
        fun close(after:()->Unit={}) {
            if(finished) { after();return }
            afterClose.add(after)
            if(closed)return
            closed=true
            watchdog?.let { main.removeCallbacks(it) }
            synchronized(lock) {
                if(active===this) {
                    if(started && !displaced)runCatching { own { disable() } }
                        .onFailure { LogUtil.warn("额外渲染关闭失败 "+it.javaClass.simpleName) }
                    active=null
                    retiring=this
                }
            }
            val finish=Runnable {
                if(!finished) {
                    finished=true
                    synchronized(lock) { if(retiring===this)retiring=null }
                    surface?.release();surface=null
                    retained?.release();retained=null
                    LogUtil.info("额外渲染已关闭 displaced=$displaced")
                    val callbacks=afterClose.toList();afterClose.clear()
                    for(callback in callbacks)runCatching { callback() }
                }
            }
            if(!render.post { main.post(finish) })main.post(finish)
        }
    }
}
