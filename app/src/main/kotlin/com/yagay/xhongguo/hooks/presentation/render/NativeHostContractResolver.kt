package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.FeatureTrace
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
        return contract?.let { NativeContractRegistry.put(loader,key,it) }
    }
    fun engineRead(loader:ClassLoader,fallback:Method?=null)=
        resolve(loader)?.engineRead(fallback) ?: NativeHostRead(null,fallback)
    fun hostRead(loader:ClassLoader,fallback:Method?=null)=
        resolve(loader)?.hostRead(fallback) ?: NativeHostRead(null,fallback)
    private data class Observed(val wrapper:WeakReference<Any>,val identity:RenderBaselineIdentity,
        val host:WeakReference<FrameLayout>,val renderer:WeakReference<View>,
        val revision:NativeHostBindRevision.Ticket?)
    // Preloading can bind several wrappers before the actual video renders.
    // Keep weak records per decoder instead of a global last-bound wrapper.
    private val observed=WeakIdentityStore<Any,Observed>()
    // Renderer-local model evidence is separate from playback-generation
    // bookkeeping. Never require the current session to have been confirmed.
    private data class LocalHost(val wrapper:WeakReference<Any>,val host:WeakReference<FrameLayout>)
    private val localHosts=WeakIdentityStore<View,LocalHost>()
    private val revisions=NativeHostBindRevision()
    private val main=android.os.Handler(Looper.getMainLooper())
    private fun rendererWithin(c:Contract,wrapper:Any,host:FrameLayout):View? {
        val holder=c.holder.get(wrapper) ?: return null
        val renderer=c.nativeView.invoke(holder) as? View ?: return null
        var parent:View?=renderer
        repeat(80) {
            if(parent===host)return renderer
            parent=parent?.parent as? View ?: return null
        }
        return null
    }
    private fun renderIdentity(wrapper:Any,engine:Any)=RenderBaselineIdentity(wrapper,engine,
        NativePlaybackSession.videoId(engine),NativePlaybackSession.identity(engine)?.generation)

    private fun remember(c:Contract,wrapper:Any,expected:Any?=null,expectedHost:FrameLayout?=null,
                         revision:NativeHostBindRevision.Ticket?=revisions.stamp(wrapper)):Boolean {
        if(Looper.myLooper()!=Looper.getMainLooper() || !revisions.settled(wrapper,revision))return false
        val engine=c.engine.get(wrapper) ?: return false
        if(expected!=null && expected!==engine)return false
        if(!NativePlaybackSession.isEngine(engine))return false
        val host=c.host.get(wrapper) as? FrameLayout ?: return false
        if(expectedHost!=null && expectedHost!==host)return false
        val renderer=rendererWithin(c,wrapper,host) ?: return false
        if(c.engine.get(wrapper)!==engine || c.host.get(wrapper)!==host || !revisions.settled(wrapper,revision))return false
        localHosts[renderer]=LocalHost(WeakReference(wrapper),WeakReference(host))
        localHosts.trimOldest(128)
        val video=NativePlaybackSession.videoId(engine)
        val generation=NativePlaybackSession.identity(engine)?.generation
        val old=observed[engine]
        val changed=old==null || old.revision!==revision || old.host.get()!==host || old.renderer.get()!==renderer ||
            !old.identity.matchesDeferred(wrapper,engine,video,generation)
        if(changed) {
            observed[engine]=Observed(WeakReference(wrapper),RenderBaselineIdentity(wrapper,engine,video,generation),
                WeakReference(host),WeakReference(renderer),revision)
            FeatureFaultGuard.run("landscape-renderer-ready") { Hooks.scheduleLandscapeTapCheck("renderer") }
            LogUtil.incr("dynamicNativeHostObserved")
            LogUtil.info("原生宿主动态验证: wrapper="+c.wrapper.name+" host="+host.javaClass.name+" renderer="+renderer.javaClass.name)
        }
        FeatureFaultGuard.run("video-fill-native-ready") { VideoFillController.nativeRendererReady(renderer,changed) }
        return true
    }
    /** Only return an actually observed and still bound native wrapper.
     * Never construct a player or invoke a lazy getter to recover one. */
    fun observedWrapper(engine:Any):Any? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        val record=observed[engine] ?: return null
        val wrapper=record.wrapper.get() ?: return null
        if(!revisions.settled(wrapper,record.revision))return null
        if(!record.identity.matches(wrapper,engine,NativePlaybackSession.videoId(engine),
            NativePlaybackSession.identity(engine)?.generation))return null
        val host=record.host.get() ?: return null
        val renderer=record.renderer.get() ?: return null
        val c=resolve(wrapper.javaClass.classLoader ?: return null) ?: return null
        return runCatching {
            wrapper.takeIf { c.engine.get(it)===engine && c.host.get(it)===host &&
                rendererWithin(c,it,host)===renderer && c.engine.get(it)===engine && c.host.get(it)===host &&
                revisions.settled(it,record.revision) }
        }.getOrNull()
    }
    /** Read the official model of this exact renderer, never a globally
     * selected video. Revalidate the physical holder and host on every read. */
    fun localVideoModel(view:View,modelType:Class<*>):Any? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        var anchor:View?=view
        repeat(6) {
            val target=anchor ?:return null
            val local=localHosts[target]
            if(local!=null) {
                val wrapper=local.wrapper.get() ?:return null
                val host=local.host.get() ?:return null
                val loader=wrapper.javaClass.classLoader ?:return null
                val c=resolve(loader) ?:return null
                return runCatching {
                    if(c.host.get(wrapper)!==host || rendererWithin(c,wrapper,host)!==target ||
                        !view.isAttachedToWindow || view.rootView!==host.rootView)return@runCatching null
                    if(target!==view) {
                        val custom=NativeRendererModes.resolve(loader)?.customMode?.declaringClass ?:return@runCatching null
                        if(!custom.isInstance(target))return@runCatching null
                        val getRender=custom.getMethod("getRenderView")
                        if(getRender.returnType!=View::class.java || getRender.invoke(target)!==view)return@runCatching null
                    }
                    val binding=NativeModelBinding.current(loader)
                    val field=binding?.model?.takeIf { it.type==modelType && it.declaringClass.isInstance(wrapper) }
                        ?: ContractResolver.typedField(wrapper.javaClass,modelType) ?:return@runCatching null
                    val model=field.get(wrapper)?.takeIf(modelType::isInstance) ?:return@runCatching null
                    // No session lookup. If the SDK already knows its VID,
                    // reject a model left over from another video.
                    val actual=PlaybackSdkContract.videoId(c.engine.get(wrapper))
                    val vid=modelType.getField("vid").get(model) as? String
                    model.takeIf { !vid.isNullOrBlank() && (actual==null || actual==vid) }
                }.getOrNull()
            }
            anchor=target.parent as? View
        }
        return null
    }
    /** Exact observed host/decoder/window evidence. This read does not adopt
     * playback, move a surface, or use a preloaded candidate. */
    fun verifiedRenderer(activity:android.app.Activity,engine:Any):View? {
        if(Looper.myLooper()!=Looper.getMainLooper() || activity.isDestroyed || activity.isFinishing ||
            activity.isInPictureInPictureMode)return null
        val root=activity.window.peekDecorView() ?:return null
        val wrapper=observedWrapper(engine) ?:return null
        val c=resolve(wrapper.javaClass.classLoader ?:return null) ?:return null
        val host=existingHost(wrapper,engine) ?:return null
        if(InAppMiniPlayer.isMiniHost(host) || InAppMiniPlayer.hasLease(engine))return null
        return runCatching { rendererWithin(c,wrapper,host)?.takeIf {
            it.rootView===root && it.isAttachedToWindow && it.isShown
        } }.getOrNull()
    }
    /** Landscape can render before the shared owner callback commits; allow
     * only a unique verified visible renderer in the dedicated window. */
    fun activeRenderer(activity:android.app.Activity,playPause:Boolean=false):View? {
        if(Looper.myLooper()!=Looper.getMainLooper())return null
        val root=activity.window.peekDecorView() ?: return null
        fun confirmed(engine:Any)=verifiedRenderer(activity,engine)
        NativePlaybackSession.currentFor(activity)?.let { confirmed(it)?.let { v->return v } }
        if(!LandscapePlaybackControls.isLandscape(activity))return null
        // A preloaded decoder is not authorized: require a visible native host
        // in this exact window, valid playback state, and a unique renderer.
        val visible=uniqueVisibleEngine(activity,root) ?:return null
        if(NativePlaybackSession.videoId(visible)==null &&
            (!playPause || NativePlaybackSession.engine()!==visible))return null
        return confirmed(visible)
    }
    /** A VID can arrive after the original render callback. Refresh only
     * the same settled physical binding, never a different renderer. */
    fun refreshLateVideo(activity:android.app.Activity,engine:Any,generation:Long) {
        val record=observed[engine] ?:return
        val wrapper=record.wrapper.get() ?:return
        val host=record.host.get() ?:return
        val renderer=record.renderer.get() ?:return
        if(!record.identity.matches(wrapper,engine,null,generation) ||
            !revisions.settled(wrapper,record.revision) || renderer.rootView!==activity.window.peekDecorView() ||
            !renderer.isAttachedToWindow || !renderer.isShown || InAppMiniPlayer.isMiniHost(host) ||
            InAppMiniPlayer.hasLease(engine))return
        val c=resolve(wrapper.javaClass.classLoader ?:return) ?:return
        if(rendererWithin(c,wrapper,host)===renderer)remember(c,wrapper,engine,host,record.revision)
    }
    fun uniqueVisibleEngine(activity:android.app.Activity,root:View):Any? {
        return observed.snapshot().asSequence().filter { (engine,record)->
            record.host.get()?.rootView===root &&
                NativePlaybackSession.state(engine) in setOf(1,2)
        }.mapNotNull { (engine,_)->engine.takeIf { verifiedRenderer(activity,it)!=null } }
            .take(2).toList().singleOrNull()
    }
    /** Immediate foreground gesture only. Validate the physical binding again
     * even if the previous session snapshot belongs to a different episode. */
    fun gestureRenderer(activity:android.app.Activity,wrapper:Any,engine:Any):View? {
        val c=resolve(wrapper.javaClass.classLoader ?:return null) ?:return null
        val revision=revisions.stamp(wrapper)
        if(!revisions.settled(wrapper,revision))return null
        val host=existingHost(wrapper,engine) ?:return null
        if(InAppMiniPlayer.isMiniHost(host) || InAppMiniPlayer.hasLease(engine))return null
        val decor=activity.window.peekDecorView() ?:return null
        val view=rendererWithin(c,wrapper,host) ?:return null
        val rect=android.graphics.Rect()
        if(view.rootView!==decor || !view.isAttachedToWindow || !view.isShown || view.alpha<=0f ||
            view.windowToken==null || view.windowToken!==decor.windowToken ||
            !view.getGlobalVisibleRect(rect) || rect.width()<decor.width*0.55f ||
            rect.height()<decor.height*0.55f)return null
        return view.takeIf { revisions.settled(wrapper,revision) && existingHost(wrapper,engine)===host &&
            rendererWithin(c,wrapper,host)===view }
    }
    fun gestureWrappers(root:View):List<Any> = observed.snapshot().mapNotNull { (engine,record)->
        val wrapper=record.wrapper.get() ?:return@mapNotNull null
        wrapper.takeIf { record.host.get()?.rootView===root &&
            revisions.settled(wrapper,record.revision) && existingEngine(wrapper)===engine &&
            existingHost(wrapper,engine)===record.host.get() }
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
        if(Looper.myLooper()==Looper.getMainLooper()) {
            FeatureFaultGuard.run("dynamic-native-host-render") { remember(c,wrapper,engine) }
            return
        }
        val identity=renderIdentity(wrapper,engine)
        val host=runCatching { c.host.get(wrapper) as? FrameLayout }.getOrNull() ?: return
        val revision=revisions.stamp(wrapper)
        val hostRef=WeakReference(host)
        val wrapperRef=WeakReference(wrapper)
        val engineRef=WeakReference(engine)
        main.post {
            FeatureFaultGuard.run("dynamic-native-host-render") {
                val w=wrapperRef.get() ?: return@run
                val e=engineRef.get() ?: return@run
                val h=hostRef.get() ?: return@run
                if(revisions.settled(w,revision) && identity.matchesDeferred(w,e,NativePlaybackSession.videoId(e),NativePlaybackSession.identity(e)?.generation))
                    remember(c,w,e,h,revision)
            }
        }
    }
    fun installDiscoveredNormalObserver(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        // Read-only wrapper evidence and mutable display parameters are distinct
        // observers in the same physical observer pipeline. Both must publish.
        val c=resolve(loader) ?: return
        val roles=NativeRenderAttachContract.verified(loader) ?: return
        if(roles.attach.declaringClass!=c.wrapper)return
        audit.observers.observe(module,roles.attach,"dynamic-normal-host-observe") { chain->
            val wrapper=chain.thisObject
            val host=chain.getArg(0) as? FrameLayout
            val mode=chain.getArg(1) as? Int
            if(wrapper==null || host==null || mode==null)null else {
                val revision=revisions.begin(wrapper)
                ({
                    if(revisions.commit(wrapper,revision) && Looper.myLooper()==Looper.getMainLooper() && roles.mode.getInt(wrapper)==mode &&
                        remember(c,wrapper,expectedHost=host,revision=revision))
                        FeatureTrace.route("dynamic-normal-host-observe",FeatureTrace.Stage.OBSERVED,"native renderer attached to verified host")
                })
            }
        }
    }
    fun installObserver(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val c=resolve(loader) ?: return
        audit.observers.observe(module,c.bind,"dynamic-native-host-observe") { chain->
            val wrapper=chain.thisObject
            val host=chain.getArg(0) as? FrameLayout
            if(wrapper==null || host==null)null else {
                val revision=revisions.begin(wrapper)
                ({
                    if(revisions.commit(wrapper,revision) && Looper.myLooper()==Looper.getMainLooper())remember(c,wrapper,expectedHost=host,revision=revision)
                    Unit
                })
            }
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
