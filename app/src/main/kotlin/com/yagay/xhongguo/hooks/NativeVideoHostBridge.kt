package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap

/** One verified native host transaction for both page and manager ownership.
 * Never invent a decoder, reuse a stale Surface holder, or mutate page layout. */
internal object NativeVideoHostBridge {
    private val main = Handler(Looper.getMainLooper())
    private data class Contract(val engine: Method,val host: Method,val bind: Method,
        val holder: Field,val getView: Method,val available: Method,val setMode: Method,
        val surfaceHelper: Field,val textureHelper: Field,val oldMode: Field,
        val newModeConfig: Field,val configMode: Field,val customMode: Field)
    private var contract: Contract? = null
    private data class Args(val host: WeakReference<FrameLayout>,val first: Boolean,
        val second: Boolean,val delayed: Boolean,val mode: Int?)
    private val observed = WeakHashMap<Any,Args>()
    private val internal = ThreadLocal<Boolean>()
    data class Snapshot(val host: FrameLayout,val mode: Int?,val first: Boolean,
        val second: Boolean,val delayed: Boolean,val observedArgs: Boolean)
    private fun log(s: String) = LogUtil.info("V3 统一视频宿主: $s")
    fun install(module: MainHook,loader: ClassLoader,pkg: String,version: String?,audit: HookBindingAudit) {
        if (pkg != TargetNames.CN_PACKAGE || version != NativeHookContract.APK_VERSION) return
        try {
            fun load(n:String) = Class.forName(n,false,loader)
            fun field(t:Class<*>,n:String,type:Class<*>) = t.getDeclaredField(n).apply {
                require(this.type == type); isAccessible=true
            }
            fun method(t:Class<*>,n:String,type:Class<*>,vararg args:Class<*>) =
                t.getDeclaredMethod(n,*args).apply { require(returnType==type); isAccessible=true }
            val w=load("l65.x"); val holder=load("q65.a"); val b=Boolean::class.javaPrimitiveType!!
            val i=Int::class.javaPrimitiveType!!; val helper=load("q65.v"); val config=load("m65.q")
            val c=Contract(method(w,"I",load(NativeHookContract.ENGINE)),method(w,"D",FrameLayout::class.java),
                method(w,"z",Void.TYPE,FrameLayout::class.java,holder,b,b,b,java.lang.Integer::class.java),
                field(w,"g",holder),method(holder,"getView",View::class.java),
                method(holder,"isSurfaceAvailable",b),method(holder,"a",Void.TYPE,i),
                field(load("q65.p"),"a",helper),field(load("q65.s"),"a",helper),
                field(load("q65.u"),"j",i),field(load("q65.x"),"j",config),
                field(config,"a",i),field(load("q65.h"),"m",i))
            val ok=audit.attempt("unified-native-host-observe",c.bind.toGenericString()) {
                module.hook(c.bind).setId("unified-native-host-observe")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                        val w0=chain.thisObject
                        val target=chain.getArg(0) as? FrameLayout
                        val own=internal.get()==true
                        val a=chain.getArg(2) as? Boolean
                        val b0=chain.getArg(3) as? Boolean
                        val d=chain.getArg(4) as? Boolean
                        val mode=chain.getArg(5) as? Int
                        val result=chain.proceed()
                        if (!own && Looper.myLooper()==Looper.getMainLooper() && w0!=null &&
                            target!=null && a!=null && b0!=null && d!=null) runCatching {
                            if (c.host.invoke(w0)===target) observed[w0]=Args(WeakReference(target),a,b0,d,mode)
                        }
                        result
                    })
            }
            if (ok) { contract=c; log("已绑定官方宿主及三种原生显示模式读取合同") }
        } catch(e:Throwable) { LogUtil.error("统一视频宿主合同绑定失败",e) }
    }
    private fun mode(c:Contract,w:Any):Int? = runCatching {
        val holder=c.holder.get(w) ?: return@runCatching null
        val view=c.getView.invoke(holder) ?: return@runCatching null
        if (c.customMode.declaringClass.isInstance(view)) return@runCatching c.customMode.getInt(view)
        val helper=when {
            c.surfaceHelper.declaringClass.isInstance(view) -> c.surfaceHelper.get(view)
            c.textureHelper.declaringClass.isInstance(view) -> c.textureHelper.get(view)
            else -> null
        } ?: return@runCatching null
        when {
            c.oldMode.declaringClass.isInstance(helper) -> c.oldMode.getInt(helper)
            c.newModeConfig.declaringClass.isInstance(helper) -> c.newModeConfig.get(helper)?.let { c.configMode.getInt(it) }
            else -> null
        }
    }.getOrNull()
    fun snapshot(w:Any,engine:Any,expected:FrameLayout):Snapshot? {
        val c=contract ?: return null
        return runCatching {
            if(c.engine.invoke(w)!==engine || c.host.invoke(w)!==expected) return@runCatching null
            val args=observed[w]?.takeIf { it.host.get()===expected }
            val actual=mode(c,w) ?: args?.mode
            if(actual==null && args==null) {
                log("原生显示参数尚未验证，跳过小窗 engine="+System.identityHashCode(engine))
                return@runCatching null
            }
            log("保存原生宿主 mode=$actual observed="+(args!=null)+" host="+System.identityHashCode(expected))
            Snapshot(expected,actual,args?.first?:false,args?.second?:false,args?.delayed?:false,args!=null)
        }.onFailure { LogUtil.error("保存原生宿主失败",it) }.getOrNull()
    }
    private fun transfer(w:Any,engine:Any,from:FrameLayout?,target:FrameLayout,
                         first:Boolean,second:Boolean,delayed:Boolean,mode:Int?):Boolean {
        val c=contract ?: return false
        if(Looper.myLooper()!=Looper.getMainLooper()) return false
        return runCatching {
            if(c.engine.invoke(w)!==engine || NativeMetadataAccess.call(engine,"isReleased")==true)
                return@runCatching false
            val current=c.host.invoke(w)
            if(current!==target && current!==from) return@runCatching false
            val prior=internal.get()
            internal.set(true)
            try {
                // APK z() resolves a fresh native holder from target itself.
                // Its holder argument is NOT a reusable original Surface.
                if(current!==target) c.bind.invoke(w,target,null,first,second,delayed,mode)
                if(c.host.invoke(w)!==target) return@runCatching false
                if(mode!=null) c.holder.get(w)?.let { c.setMode.invoke(it,mode) }
                log("原生宿主切换 engine="+System.identityHashCode(engine)+" target="+
                    System.identityHashCode(target)+" mode=$mode")
                true
            } finally { if(prior==null) internal.remove() else internal.set(prior) }
        }.onFailure { LogUtil.error("统一宿主切换失败",it) }.getOrDefault(false)
    }
    fun mount(w:Any,engine:Any,from:FrameLayout?,target:FrameLayout):Boolean =
        transfer(w,engine,from,target,false,false,false,0)
    fun restore(w:Any,engine:Any,from:FrameLayout?,original:Snapshot):Boolean =
        transfer(w,engine,from,original.host,original.first,original.second,original.delayed,original.mode)
    fun bound(w:Any,engine:Any,host:FrameLayout):Boolean = runCatching {
        val c=contract ?: return@runCatching false
        c.engine.invoke(w)===engine && c.host.invoke(w)===host
    }.getOrDefault(false)
    private fun within(view:View,host:FrameLayout):Boolean {
        var node:View?=view
        repeat(16) {
            if(node===host) return true
            node=node?.parent as? View
        }
        return false
    }
    /** A host reference is not proof of a renderable Surface. Bounded,
     * read-only verification after Android has laid out the new target. */
    fun verify(w:Any,engine:Any,host:FrameLayout,label:String,stillCurrent:()->Boolean,
               done:(Boolean)->Unit,attempt:Int=0) {
        main.postDelayed({
            if(!stillCurrent()) return@postDelayed
            val c=contract
            val ready=runCatching {
                if(c==null || !bound(w,engine,host)) return@runCatching false
                val holder=c.holder.get(w) ?: return@runCatching false
                val view=c.getView.invoke(holder) as? View ?: return@runCatching false
                within(view,host) && view.width>0 && view.height>0 && c.available.invoke(holder)==true
            }.getOrDefault(false)
            if(ready || attempt>=5) {
                log("宿主渲染验证 label=$label ready=$ready bound="+bound(w,engine,host)+
                    " host="+host.width+"x"+host.height+" mode="+(c?.let { mode(it,w) }))
                done(ready)
            } else verify(w,engine,host,label,stillCurrent,done,attempt+1)
        },if(attempt==0) 100L else 250L)
    }
}
