package com.yagay.xhongguo.hooks

import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Field

/** The native TextureRender handoff proves its option and SDK output operations.
 * This experimental display path never changes the engine's primary holder.
 * Native handoff always wins; do not replace its draw listener. */
internal object ExtraSurfaceMiniBackend {
    data class OutputRole(val option:Int,val add:Int,val remove:Int=2,val clearAll:Int=3) {
        fun encode()="$option|$add|$remove|$clearAll"
        fun operation(value:Int)=when(value) {
            add->ExtraOutputClaims.Kind.ADD
            remove->ExtraOutputClaims.Kind.REMOVE
            clearAll->ExtraOutputClaims.Kind.CLEAR_ALL
            else->ExtraOutputClaims.Kind.UNKNOWN
        }
        companion object {
            fun decode(value:String):OutputRole? {
                val parts=value.split('|')
                if(parts.size!=4)return null
                val option=parts[0].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                // The SDK branch is independently proven in the APK scan.
                if(parts.drop(1)!=listOf("1","2","3"))return null
                return OutputRole(option,1)
            }
        }
    }
    private val outputRole=NativeContractRegistry.Key("extra-surface-output",OutputRole::class.java)
    fun accept(loader:ClassLoader,role:OutputRole):Boolean {
        if(role.option!=141)return false // separately proven SDK option branch
        return NativeContractRegistry.accept(loader,outputRole,role)
    }
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val internal = ThreadLocal<Boolean>()
    private val foreign = WeakIdentityStore<Any,ExtraOutputClaims>()
    private data class Contract(val role:OutputRole,val texture:Method,val output:Method,val option:Method,
        val handler:Method,val primary:Method,val textureOwner:Field,
        val outputs:Field,val textureHandler:Method,val textureOption:Method,val textureOutput:Method,val texturePrimary:Method,val callbackEnabled:Field)
    @Volatile private var contract:Contract?=null
    private var active:Lease?=null
    private var retiring:Lease?=null
    /** A native transfer cannot race the render-handler retirement of a
     * module-owned extra Surface. Both display adapters use this gate. */
    fun permitsHostTransfer(engine:Any):Boolean {
        val pending=synchronized(lock) {
            if(active!=null)return false
            retiring
        } ?: return true
        main.post { pending.tryFinishClose() }
        // Do not reflect into the native engine while holding the shared
        // command lock. Recheck the captured lease after reading ownership.
        val independent=!pending.conflictsWith(engine)
        return synchronized(lock) { active==null && (retiring==null || retiring===pending && independent) }
    }

    @Synchronized fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        if(contract!=null)return
        val role=NativeContractRegistry.get(loader,outputRole) ?: return
        runCatching {
            val engine=Class.forName(NativeHookContract.ENGINE,false,loader)
            val surface=Class.forName("com.ss.texturerender.VideoSurface",false,loader)
            val texture=Class.forName("com.ss.texturerender.VideoSurfaceTexture",false,loader)
            val ownerField=surface.getDeclaredField("mSurfaceTexture").apply { isAccessible=true }
            val outputField=texture.getDeclaredField("mExtraSurfaceMap").apply { isAccessible=true }
            val textureHandler=texture.getMethod("getRenderHandler")
            val callbackEnabled=texture.getDeclaredField("mEnableExtraSurfaceRenderCallback").apply { isAccessible=true }
            require(callbackEnabled.type==Integer.TYPE && !java.lang.reflect.Modifier.isStatic(callbackEnabled.modifiers))
            require(ownerField.type==texture && outputField.type==java.util.HashMap::class.java &&
                textureHandler.returnType==Handler::class.java && !java.lang.reflect.Modifier.isStatic(ownerField.modifiers) &&
                !java.lang.reflect.Modifier.isStatic(outputField.modifiers))
            val c=Contract(role,engine.getMethod("getTextureSurface"),surface.getMethod("setExtraRenderSurface",Surface::class.java,Integer.TYPE),
                surface.getMethod("setIntOption",Integer.TYPE,Integer.TYPE),surface.getMethod("getRenderhandler"),
                surface.getMethod("getRenderSurface"),ownerField,outputField,textureHandler,
                texture.getMethod("setOption",Integer.TYPE,Integer.TYPE),
                texture.getMethod("setExtraSurface",Surface::class.java,Integer.TYPE),
                texture.getMethod("getRenderSurface"),callbackEnabled)
            require(c.texture.returnType==surface && c.output.returnType==Void.TYPE &&
                c.option.returnType==Void.TYPE && c.handler.returnType==Handler::class.java &&
                c.primary.returnType==Surface::class.java && c.textureOption.returnType==Void.TYPE &&
                c.textureOutput.returnType==Void.TYPE && c.texturePrimary.returnType==Surface::class.java &&
                c.textureOption.declaringClass==texture && c.textureOutput.declaringClass==texture &&
                c.texturePrimary.declaringClass==texture)
            val option=audit.attempt("mini-extra-native-option",c.textureOption.toGenericString()) {
                NativeHookRegistrar.install(module,c.textureOption,"xh_mini_extra_native_option",Hooker { chain ->
                        val s=chain.thisObject
                        val key=chain.getArg(0) as? Int
                        val value=chain.getArg(1) as? Int
                        if(internal.get()==true || s==null || key!=role.option || value==null)chain.proceed()
                        else nativeCommand(s,ExtraOutputClaims.Kind.OPTION,null,value!=0) { chain.proceed() }
                    })
            }
            val output=audit.attempt("mini-extra-native-output",c.textureOutput.toGenericString()) {
                NativeHookRegistrar.install(module,c.textureOutput,"xh_mini_extra_native_output",Hooker { chain ->
                        val s=chain.thisObject
                        val operation=chain.getArg(1) as? Int
                        val target=chain.getArg(0) as? Surface
                        if(internal.get()==true || s==null || operation==null)chain.proceed()
                        else nativeCommand(s,role.operation(operation),target,false) { chain.proceed() }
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

    /** Option 141 and physical Surface ownership are independent claims.
     * A failed or in-flight operation never authorizes an overlay. */
    private fun nativeCommand(texture:Any,kind:ExtraOutputClaims.Kind,target:Surface?,enable:Boolean,proceed:()->Any?):Any? {
        val claims:ExtraOutputClaims
        val ticket:ExtraOutputClaims.Ticket
        val affected:Lease?
        synchronized(lock) {
            claims=foreign[texture] ?: ExtraOutputClaims().also { foreign[texture]=it }
            ticket=claims.begin(kind,target,enable)
            affected=(active ?: retiring)?.takeIf { it.ownsTexture(texture) }
            if(affected!=null && !affected.displaced) {
                affected.displaced=true
                if(affected.started)runCatching { own { affected.retireOutput(disableOption=true) } }
                    .onFailure { LogUtil.warn("额外渲染原生接管前关闭失败 "+it.javaClass.simpleName) }
                main.post { affected.fail("native-handoff") }
            }
        }
        var completed=false
        try {
            return proceed().also { completed=true }
        } finally {
            synchronized(lock) {
                val settled=claims.finish(ticket,completed)
                if(!claims.busy() && foreign[texture]===claims)foreign.remove(texture)
                if(affected!=null && (active===affected || retiring===affected)) {
                    affected.nativeRevision++
                    if(settled && affected.acceptNativeRetirement(kind,target,enable))
                        main.post { affected.tryFinishClose() }
                }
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
            val nativeTexture=c.textureOwner.get(s) ?: return@runCatching null
            if(c.textureHandler.invoke(nativeTexture)!==handler)return@runCatching null
            synchronized(lock) {
                if(active!=null || retiring!=null || foreign[nativeTexture]?.busy()==true) { LogUtil.info("额外渲染跳过 reason=occupied-or-retiring");return@runCatching null }
                Lease(c,engine,s,nativeTexture,handler,current,ready,failed).also { active=it }
            }
        }.onFailure { LogUtil.warn("额外渲染准备失败 "+it.javaClass.simpleName) }.getOrNull()
    }

    internal class Lease internal constructor(private val contractValue:Any,private val engine:Any,
        val renderer:Surface,private val nativeTexture:Any,private val render:Handler,private val current:()->Boolean,
        private val ready:()->Unit,private val failed:(String)->Unit):TextureView.SurfaceTextureListener {
        private val c0 get()=contractValue as Contract
        fun ownsEngine(value:Any)=engine===value
        fun ownsTexture(value:Any)=nativeTexture===value
        fun conflictsWith(value:Any):Boolean {
            if(ownsEngine(value))return true
            return runCatching {
                val other=c0.texture.invoke(value) as? Surface ?: return@runCatching true
                val otherTexture=c0.textureOwner.get(other) ?: return@runCatching true
                other===renderer || otherTexture===nativeTexture
            }.getOrDefault(true)
        }
        private var view:TextureView?=null
        private var surface:Surface?=null
        private var retained:SurfaceTexture?=null
        private var submittedTexture:SurfaceTexture?=null
        @Volatile private var closed=false
        @Volatile private var finished=false
        @Volatile var displaced=false
        @Volatile var started=false
        @Volatile private var optionDisabled=true
        @Volatile private var outputRemoved=true
        private var closeScheduled=false
        private var closeRetries=0
        private var closeProbe=0L
        private var closeProbeTimeout:Runnable?=null
        private var retryPending=false
        // Access under the shared ownership lock. A native command can
        // supersede even a completed render-thread observation.
        var nativeRevision=0L
        private var drawn=false
        private var preflight=0L
        private var lastFrame=0L
        private var failureSent=false
        private var watchdog:Runnable?=null
        private val afterClose=ArrayList<()->Unit>()
        fun retireOutput(disableOption:Boolean) {
            // Dispatch directly to the original physical texture. Both
            // audited SDK facades delegate to these exact methods. A reused
            // facade cannot redirect cleanup to the replacement renderer.
            require(c0.textureHandler.invoke(nativeTexture)===render)
            if(disableOption && !optionDisabled) {
                c0.textureOption.invoke(nativeTexture,c0.role.option,0)
                optionDisabled=true
            }
            if(!outputRemoved) {
                val target=surface ?: error("extra Surface missing")
                // The official render cleanup also avoids removing a Surface
                // which has become the primary renderer.
                require(c0.texturePrimary.invoke(nativeTexture)!==target)
                c0.textureOutput.invoke(nativeTexture,target,c0.role.remove)
                outputRemoved=true
            }
        }
        private fun retired()=outputRemoved && (displaced || optionDisabled)
        fun acceptNativeRetirement(kind:ExtraOutputClaims.Kind,target:Surface?,enable:Boolean):Boolean {
            when(kind) {
                ExtraOutputClaims.Kind.OPTION->if(!enable)optionDisabled=true
                ExtraOutputClaims.Kind.REMOVE->if(target!=null && target===surface)outputRemoved=true
                ExtraOutputClaims.Kind.CLEAR_ALL->outputRemoved=true
                ExtraOutputClaims.Kind.ADD->if(target!=null && target===surface)outputRemoved=false
                else->Unit
            }
            return retired()
        }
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
            // TextureView may reattach while the original output is still
            // owned by EGL. Never replace that Surface or its release record.
            if(surface!=null || submittedTexture!=null) { main.post { fail("extra-view-replaced") };return }
            val target=Surface(texture)
            submittedTexture=texture
            surface=target
            val request=++preflight
            // The original app may have installed an output before our hook
            // became ready. Check real SDK ownership on the render thread.
            // Any intercepted native command while waiting displaces this lease.
            if(!render.post {
                val clear=runCatching {
                    c0.textureHandler.invoke(nativeTexture)===render &&
                        c0.callbackEnabled.getInt(nativeTexture)==0 &&
                        (c0.outputs.get(nativeTexture) as? Map<*,*>)?.isEmpty()==true
                }.getOrDefault(false)
                main.post mainDelivery@{
                    if(closed || displaced || preflight!=request || surface!==target || submittedTexture!==texture)return@mainDelivery
                    if(!clear || !current()) { fail("extra-native-output-occupied");return@mainDelivery }
                    val ok=runCatching {
                        synchronized(lock) {
                            require(active===this && foreign[nativeTexture]?.busy()!=true && !displaced &&
                                c0.textureOwner.get(renderer)===nativeTexture && c0.textureHandler.invoke(nativeTexture)===render &&
                                c0.callbackEnabled.getInt(nativeTexture)==0 && target.isValid)
                            own {
                                started=true
                                optionDisabled=false
                                c0.textureOption.invoke(nativeTexture,c0.role.option,1)
                                outputRemoved=false
                                c0.textureOutput.invoke(nativeTexture,target,c0.role.add)
                            }
                        }
                    }.isSuccess
                    if(!ok)fail("extra-bind-failed")
                }
            })main.post { fail("extra-render-preflight-rejected") }
        }
        override fun onSurfaceTextureSizeChanged(texture:SurfaceTexture,width:Int,height:Int)=Unit
        override fun onSurfaceTextureUpdated(texture:SurfaceTexture) {
            if(closed || displaced || !started || submittedTexture!==texture || !current())return
            lastFrame=android.os.SystemClock.uptimeMillis()
            if(!drawn) {
                drawn=true
                LogUtil.info("额外渲染首帧成功，原生宿主未迁移")
                ready()
            }
        }
        override fun onSurfaceTextureDestroyed(texture:SurfaceTexture):Boolean {
            if(finished || submittedTexture!==texture)return true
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
            preflight++
            watchdog?.let { main.removeCallbacks(it) }
            synchronized(lock) {
                if(active===this) {
                    if(started)runCatching { own { retireOutput(disableOption=!displaced) } }
                        .onFailure { LogUtil.warn("额外渲染关闭失败 "+it.javaClass.simpleName) }
                    active=null
                    retiring=this
                }
            }
            tryFinishClose()
        }
        private fun retryClose(reason:String) {
            if(retryPending)return
            if(closeRetries++<4) {
                retryPending=true
                main.postDelayed({retryPending=false;tryFinishClose()},250L)
            } else if(closeRetries==5) {
                LogUtil.warn("额外渲染关闭尚未确认：$reason，保留 Surface")
                FeatureTrace.route("mini-extra-retirement",FeatureTrace.Stage.BLOCKED,reason)
            }
        }
        /** Read the audited EGL ownership map only on its actual render
         * thread (or after that thread has terminated). A returned void
         * SDK call or a queued barrier alone cannot prove release. */
        private fun outputAbsent(target:Surface?):Boolean = runCatching {
            if(target==null)return@runCatching true
            val currentHandler=c0.textureHandler.invoke(nativeTexture)
            if(currentHandler!=null && currentHandler!==render)return@runCatching false
            if(Looper.myLooper()!=render.looper && render.looper.thread.isAlive)return@runCatching false
            val map=c0.outputs.get(nativeTexture) as? Map<*,*> ?: return@runCatching false
            map.keys.none { it===target }
        }.getOrDefault(false)
        fun tryFinishClose() {
            if(Looper.myLooper()!=Looper.getMainLooper()) { main.post { tryFinishClose() };return }
            if(!closed || finished || closeScheduled || retryPending)return
            val probe=++closeProbe
            val revision:Long
            val target:Surface?
            synchronized(lock) {
                if(retiring!==this)return
                if(!retired())runCatching { own { retireOutput(disableOption=!displaced && foreign[nativeTexture]?.busy()!=true) } }
                    .onFailure { LogUtil.warn("额外渲染关闭重试失败 "+it.javaClass.simpleName) }
                revision=nativeRevision
                target=surface
                closeScheduled=true
            }
            fun complete(absent:Boolean) {
                if(probe!=closeProbe || !closeScheduled)return
                closeProbeTimeout?.let(main::removeCallbacks)
                closeProbeTimeout=null
                var retry=false
                synchronized(lock) {
                    if(finished || retiring!==this)return
                    closeScheduled=false
                    if(!absent || nativeRevision!=revision || (foreign[nativeTexture]?.inFlight()==true)) {
                        // Missing proof after the barrier permits a bounded
                        // repeat of removal of OUR exact output, never clear-all.
                        if(!absent)outputRemoved=false
                        retry=true
                    } else if(!displaced && !optionDisabled && renderer.isValid && render.looper.thread.isAlive) {
                        retry=true
                    } else {
                        finished=true
                        retiring=null
                    }
                }
                if(retry) { retryClose("原生 EGL 所有权或命令顺序未确认");return }
                surface?.release();surface=null
                retained?.release();retained=null;submittedTexture=null
                LogUtil.info("额外渲染已关闭，EGL map 确认无该输出 displaced=$displaced")
                FeatureTrace.route("mini-extra-retirement",if(target!=null)FeatureTrace.Stage.RESTORED else FeatureTrace.Stage.OBSERVED,
                    if(target!=null)"render thread confirmed extra output absent" else "no output submitted")
                val callbacks=afterClose.toList();afterClose.clear()
                for(callback in callbacks)runCatching { callback() }
            }
            if(target==null)complete(true)
            else if(render.post { val absent=outputAbsent(target);main.post { complete(absent) } }) {
                // A looper may quit after accepting the post. Do not leave a
                // permanently scheduled probe with no completion callback.
                val timeout=Runnable {
                    if(probe==closeProbe && closeScheduled) {
                        if(!render.looper.thread.isAlive)complete(outputAbsent(target))
                        else complete(false)
                    }
                }
                closeProbeTimeout=timeout
                main.postDelayed(timeout,1000L)
            } else {
                if(!render.looper.thread.isAlive)complete(outputAbsent(target))
                else complete(false)
            }
        }
    }
}
