package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Verified modern native swipe path. No independent release queue, no Surface
 * mutation, no simulated input, no global config replacement. Unknown contracts
 * retain official behavior. Only read-only timing is installed for other paths. */
internal object NativeSwipePerformanceController {
    const val KEY="native_swipe_delayed_release"
    private data class Configuration(val master:Boolean,val delayed:Boolean)
    @Volatile private var configuration=Configuration(false,false)
    private val master get()=configuration.master
    private val delayed get()=configuration.delayed
    fun configure(enabled:Boolean,requested:Boolean) {
        configuration=Configuration(enabled,enabled && requested)
    }
    private val diagnostic=SwipeDiagnosticBudget()
    private class Reset(val adapter:Any,val allowDelay:Boolean) {
        var original:Any?=null
        var replacement:Any?=null
        var nativeMode:String?=null
    }
    private class Switch(val old:Any?,val next:Any?) {
        var external:Any?=null
        var created=0
    }
    private class Bind(val index:Int) {
        var width=0
        var height=0
        var lookupMs=0L
        var sizeMs=0L
        var sizeCalls=0
        var streamSize:VideoStreamRepository.Geometry?=null
    }
    private val reset=ThreadLocal<Reset>()
    private val switching=ThreadLocal<Switch>()
    private val binding=ThreadLocal<Bind>()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    private fun active()=master && main() && UiWorkBudget.fastInteractive()
    private fun elapsed(at:Long)=SystemClock.uptimeMillis()-at
    private fun time(label:String,at:Long) {
        val ms=elapsed(at)
        if(ms>=4L)LogUtil.info("原生滑动耗时 $label ${ms}ms")
    }
    private var releaseInstalled=false
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,foreground:()->Activity?,
                discovered:Boolean=false) {
        val modern=NativeRuntimeProfile.modern(loader)
        if(discovered && releaseInstalled)return
        if(!modern && !discovered) {
            LogUtil.info("原生滑动合同: wait for DEX discovery; native unchanged")
            return
        }
        val resolved=NativeSwipeReleaseContract.get(loader)
        if(discovered && resolved==null)return
        fun load(n:String)=Class.forName(n,false,loader)
        fun hook(id:String,m:Method,body:Hooker):Boolean {
            require(!Modifier.isAbstract(m.modifiers) && !Modifier.isStatic(m.modifiers))
            m.isAccessible=true
            return audit.attempt(id,m.toGenericString()) {
                NativeHookRegistrar.install(module,m,id,body)
            }
        }
        try {
            val binding=resolved ?: NativeSwipeReleaseContract.verifiedModern(loader) ?: error("release contract missing")
            val adapter=binding.adapter
            val handler=binding.handler
            val player=binding.player
            val current=binding.current
            val next=binding.next
            val handlerLazy=binding.handlerLazy
            val isInitialized=handlerLazy.type.getMethod("isInitialized").apply { require(returnType==Boolean::class.javaPrimitiveType) }
            val getHandler=binding.getHandler
            val wrapper=binding.wrapper
            val engineField=binding.engine
            fun existingEngine(w:Any?):Any?=if(w!=null && wrapper.isInstance(w))engineField.get(w) else null
            val pending=binding.pending
            val callback=binding.callback
            val resetMethod=binding.reset
            val switchMethod=binding.switch
            val config=binding.config
            val lazyField=binding.configLazy
            val enable=config.getDeclaredField("enable").apply { require(type==Boolean::class.javaPrimitiveType);isAccessible=true }
            val timeout=config.getDeclaredField("timeoutMs").apply { require(type==Long::class.javaPrimitiveType);isAccessible=true }
            val ctor=config.getDeclaredConstructor(Boolean::class.javaPrimitiveType,Long::class.javaPrimitiveType).apply { isAccessible=true }
            val lazy=if(modern) lazyField.get(null) ?: error("missing native Lazy") else null
            val getter=lazy?.javaClass?.getMethod("getValue")?.apply { require(parameterCount==0 && returnType==Any::class.java) }
            val lazyBound=modern && getter!=null && hook("xh_swipe_release_config",getter,Hooker { chain->
                val scope=reset.get()
                if(scope==null || !scope.allowDelay || chain.thisObject!==lazy)return@Hooker chain.proceed()
                val original=chain.proceed()
                if(original==null || !config.isInstance(original))return@Hooker original
                // Preserve an already-enabled official policy including its timeout.
                runCatching {
                    if(enable.getBoolean(original))original
                    else {
                        if(scope.original==null) {
                            scope.original=original
                            val value=timeout.getLong(original)
                            scope.replacement=ctor.newInstance(true,if(value in 150L..1000L)value else 500L)
                        }
                        if(scope.original===original)scope.replacement ?: original else original
                    }
                }.getOrDefault(original)
            })
            val resetBound=hook("xh_swipe_native_reset",resetMethod,Hooker { chain->
                if(!active())return@Hooker chain.proceed()
                val adapterObject=chain.thisObject ?: return@Hooker chain.proceed()
                val a=foreground()
                val mayDelay=modern && delayed && lazyBound && a!=null && a.hasWindowFocus() &&
                    NativePlaybackSession.ownership()==NativePlaybackSession.Ownership.PAGE &&
                    !PlaybackCoordinator.isAppBackground() && !PlaybackTransport.inProgress() &&
                    !SystemMediaBridge.userTransportActive() && !AudioFocusCoordinator.blocksPauseProtection() &&
                    runCatching {
                        val engine=NativePlaybackSession.currentFor(a) ?: return@runCatching false
                        val holder=handlerLazy.get(adapterObject) ?: return@runCatching false
                        if(isInitialized.invoke(holder)!=true)return@runCatching false
                        val h=getHandler.invoke(adapterObject) ?: return@runCatching false
                        val old=current.get(h) ?: return@runCatching false
                        existingEngine(old)===engine
                    }.getOrDefault(false)
                val previous=reset.get()
                val scope=Reset(adapterObject,mayDelay)
                reset.set(scope)
                val at=SystemClock.uptimeMillis()
                try { chain.proceed() }
                finally {
                    if(previous==null)reset.remove() else reset.set(previous)
                    runCatching {
                        val p=pending.get(adapterObject)
                        val scheduled=callback.get(adapterObject)!=null
                        if(scope.nativeMode=="CUSTOM_DELAY" && scope.replacement!=null && p!=null && scheduled)
                            LogUtil.incr("nativeSwipeDelayApplied")
                        if(diagnostic.allow("reset",elapsed(at)))LogUtil.info("原生滑动 reset elapsedMs="+elapsed(at)+" mode="+scope.nativeMode+
                            " requested="+mayDelay+" copied="+(scope.replacement!=null)+" pending="+(p!=null)+" callback="+scheduled)
                    }
                }
            })
            val switchBound=hook("xh_swipe_native_switch",switchMethod,Hooker { chain->
                if(!active() && reset.get()==null)return@Hooker chain.proceed()
                val h=chain.thisObject ?: return@Hooker chain.proceed()
                val scope=runCatching { Switch(current.get(h),next.get(h)) }.getOrNull() ?: return@Hooker chain.proceed()
                reset.get()?.nativeMode=(chain.getArg(2) as? Enum<*>)?.name
                val previous=switching.get()
                switching.set(scope)
                val at=SystemClock.uptimeMillis()
                val oldEngine=runCatching { existingEngine(scope.old) }.getOrNull()
                try {
                    if(modern)NativeTransitionContext.withOldEngine(oldEngine) { chain.proceed() }
                    else chain.proceed()
                }
                finally {
                    if(previous==null)switching.remove() else switching.set(previous)
                    runCatching {
                        val now=current.get(h)
                        val path=when {
                            now==null->"unknown"
                            now===scope.external->"external-prepared"
                            now===scope.next && now!==scope.old->"neighbor-prepared"
                            now===scope.old->"same"
                            scope.created>0->"new-player"
                            else->"unclassified"
                        }
                        if(diagnostic.allow("switch",elapsed(at)))LogUtil.info("原生滑动 switch elapsedMs="+elapsed(at)+" path="+path+" created="+scope.created+
                            " nativeMode="+reset.get()?.nativeMode)
                    }
                }
            })
            val lookup=binding.lookup
            val lookupBound=hook("xh_swipe_prepared_lookup",lookup,Hooker { chain->
                val scope=switching.get() ?: return@Hooker chain.proceed()
                val at=SystemClock.uptimeMillis()
                val result=chain.proceed()
                scope.external=result
                time("prepared-lookup",at)
                result
            })
            val create=binding.create
            val createBound=hook("xh_swipe_player_create",create,Hooker { chain->
                val scope=switching.get() ?: return@Hooker chain.proceed()
                val at=SystemClock.uptimeMillis()
                try { chain.proceed() }
                finally { scope.created++;time("player-create",at) }
            })
            // Use the concrete wrapper already discovered by the typed host contract.
            // The release observer is read-only; refuse mismatched signatures.
            require(player.methods.any { it.name=="release" && it.parameterCount==0 && it.returnType==Void.TYPE })
            val release=wrapper.getDeclaredMethod("release").apply { require(returnType==Void.TYPE) }
            hook("xh_swipe_player_release",release,Hooker { chain->
                if(!master || !main())return@Hooker chain.proceed()
                val at=SystemClock.uptimeMillis()
                try { chain.proceed() }
                finally { time("player-release",at) }
            })
            releaseInstalled=resetBound && switchBound && (!modern || lazyBound)
            LogUtil.info("原生滑动合同: source="+(if(resolved!=null)"dex" else "verified-family")+
                " delay="+(lazyBound&&resetBound)+" switch=$switchBound lookup=$lookupBound create=$createBound")
        } catch(e:Throwable) { LogUtil.warn("原生滑动释放合同不可用 "+e.javaClass.simpleName+": "+e.message) }
        if(discovered || !modern)return
        // Independent read-only geometry/bind contract. Do not mutate the
        // shared VideoModelInfo cache or substitute unverified stream sizes.
        try {
            val adapter=load("com.dragon.read.component.shortvideo.impl.v2.view.adapter.a")
            val holder=load("com.dragon.read.recyler.AbsRecyclerViewHolder")
            val bind=adapter.getDeclaredMethod("onBindViewHolder",holder,Int::class.javaPrimitiveType)
                .apply { require(returnType==Void.TYPE) }
            val bindBound=hook("xh_swipe_native_bind",bind,Hooker { chain->
                if(!active())return@Hooker chain.proceed()
                val previous=binding.get()
                val scope=Bind(chain.getArg(1) as? Int ?: -1)
                binding.set(scope)
                val at=SystemClock.uptimeMillis()
                try { chain.proceed() }
                finally {
                    if(previous==null)binding.remove() else binding.set(previous)
                    if(diagnostic.allow("bind",elapsed(at)))LogUtil.info("原生滑动 bind index="+scope.index+" elapsedMs="+elapsed(at)+
                        " cacheSize="+scope.width+"x"+scope.height+" lookupMs="+scope.lookupMs+
                        " sizeCalls="+scope.sizeCalls+" sizeMs="+scope.sizeMs+
                        " verifiedStreamSize="+scope.streamSize+" mismatch="+
                        (scope.streamSize?.let { it.width!=scope.width || it.height!=scope.height }))
                }
            })
            val modelRepo=load("com.dragon.read.component.shortvideo.impl.v2.data.b")
            val info=load("ww4.v")
            val model=load("com.ss.ttvideoengine.model.VideoModel")
            val modelField=info.getDeclaredField("a").apply { require(type==model);isAccessible=true }
            val width=info.getDeclaredField("b").apply { require(type==Int::class.javaPrimitiveType);isAccessible=true }
            val height=info.getDeclaredField("c").apply { require(type==Int::class.javaPrimitiveType);isAccessible=true }
            val get=modelRepo.getDeclaredMethod("f",String::class.java,Boolean::class.javaPrimitiveType).apply { require(returnType==info) }
            val sizeBound=hook("xh_swipe_cached_size",get,Hooker { chain->
                val scope=binding.get() ?: return@Hooker chain.proceed()
                val at=SystemClock.uptimeMillis()
                val result=chain.proceed()
                scope.lookupMs+=elapsed(at)
                if(result!=null)runCatching {
                    scope.width=width.getInt(result);scope.height=height.getInt(result)
                    scope.streamSize=modelField.get(result)?.let(NativePlaybackQuality::geometry)
                }
                result
            })
            var renderBound=0
            for((i,name) in listOf(NativeFamilyContract.modern.render.oldMode,NativeFamilyContract.modern.render.newMode).withIndex()) {
                val method=load(name).getDeclaredMethod("setVideoSize",Int::class.javaPrimitiveType,Int::class.javaPrimitiveType)
                    .apply { require(returnType==Boolean::class.javaPrimitiveType) }
                if(hook("xh_swipe_render_size_"+i,method,Hooker { chain->
                    val scope=binding.get()
                    if(scope==null && !active())return@Hooker chain.proceed()
                    val at=SystemClock.uptimeMillis()
                    val result=chain.proceed()
                    val ms=elapsed(at)
                    if(scope!=null) { scope.sizeCalls++;scope.sizeMs+=ms }
                    if((ms>=4L || result==true) && diagnostic.allow("size",ms))LogUtil.info("原生滑动 size "+chain.getArg(0)+"x"+chain.getArg(1)+" changed="+result+" elapsedMs="+ms)
                    result
                }))renderBound++
            }
            LogUtil.info("原生滑动尺寸合同: bind=$bindBound cache=$sizeBound render=$renderBound")
        } catch(e:Throwable) { LogUtil.warn("原生滑动尺寸合同不可用 "+e.javaClass.simpleName+": "+e.message) }
    }
}
