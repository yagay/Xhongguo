package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.PlayerControlPolicy.Item
import com.yagay.xhongguo.PlayerControlPolicy.Scope
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.util.WeakHashMap
import java.lang.reflect.Modifier

/** Track the entrance session that owns the pooled Lynx host. */
internal object SameProductHotspots {
    private const val OWNER="same-product-hotspots"
    data class Match(val observer:String,val parent:String,val context:String,val session:String,val view:String,val recycle:String) {
        fun encode()=listOf(observer,parent,context,session,view,recycle).joinToString("|")
        companion object {
            fun decode(encoded:String):Match? {
                val p=encoded.split('|')
                if(p.size!=6 || p.any { it.isBlank() || it.length>512 })return null
                return Match(p[0],p[1],p[2],p[3],p[4],p[5])
            }
        }
    }
    private data class Binding(val parent:java.lang.reflect.Field,val context:java.lang.reflect.Field,
        val session:java.lang.reflect.Field,val view:java.lang.reflect.Field,
        val recycle:java.lang.reflect.Method,val emit:java.lang.reflect.Method)
    private val key=NativeContractRegistry.Key(OWNER,Binding::class.java)
    private val main=Handler(Looper.getMainLooper())
    @Volatile private var selected=emptySet<Scope>()
    private val roots=WeakHashMap<View,Scope>()

    fun configure(master:Boolean,options:Set<PlayerControlPolicy.Option>) {
        val next=if(master) options.filter { it.item==Item.SAME_PRODUCT_HOTSPOTS }.map { it.scope }.toSet() else emptySet()
        if(next==selected)return
        selected=next
        main.post { roots.entries.toList().forEach { (v,scope)->apply(v,scope) } }
    }

    private fun scope(context:Context?):Scope? {
        var c=context
        repeat(12) {
            when(val value=c) {
                is Activity -> return when(NativeBusinessResolver.knownPage(value.javaClass)) {
                    NativeBusinessResolver.Page.FEED->Scope.HOME
                    NativeBusinessResolver.Page.SERIES->Scope.SERIES
                    else->if(NativeMetadataAccess.extendsType(value.javaClass,
                        "com.dragon.read.component.shortvideo.impl.albumdetail.VideoAlbumDetailActivity"))Scope.SERIES else null
                }
                is ContextWrapper -> { val base=value.baseContext;if(base===value)return null;c=base }
                else->return null
            }
        }
        return null
    }
    private fun release(v:View) {
        ViewMutationRegistry.release(v,OWNER) { value->if(v.visibility!=value)v.visibility=value }
    }
    private fun apply(v:View,scope:Scope) {
        if(scope !in selected) { release(v);return }
        if(!ViewMutationRegistry.owns(v,OWNER)) {
            ViewMutationRegistry.hide(v,OWNER) { value->if(v.visibility!=value)v.visibility=value }
            FeatureTrace.feature(PlayerControlPolicy.Option(scope,Item.SAME_PRODUCT_HOTSPOTS).key,
                Stage.APPLIED,"native entrance session host")
            LogUtil.info("搜同款热点已清理 scope="+scope.name+" root="+v.javaClass.name)
        }
    }
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val observer=load(match.observer)
            require(load("kotlinx.coroutines.flow.FlowCollector").isAssignableFrom(observer))
            fun field(owner:Class<*>,name:String)=owner.getDeclaredField(name).apply {
                require(!Modifier.isStatic(modifiers));isAccessible=true
            }
            val parent=field(observer,match.parent)
            val context=field(parent.type,match.context)
            require(context.type==Context::class.java)
            val session=field(parent.type,match.session)
            val view=field(session.type,match.view)
            require(FrameLayout::class.java.isAssignableFrom(view.type))
            Binding(parent,context,session,view,
                NativeMethodRole.concrete(parent.type,match.recycle,Void.TYPE,java.lang.Boolean.TYPE),
                NativeMethodRole.concrete(observer,"emit",Any::class.java,Any::class.java,load("kotlin.coroutines.Continuation")))
        }.getOrNull() ?: return false
        NativeContractRegistry.put(loader,key,binding)
        return true
    }
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        val binding=NativeContractRegistry.get(loader,key) ?: return
        runCatching {
            val (parent,context,current,view,recycle,emit)=binding
            fun target(c:Any?):View?=c?.let { current.get(it) }?.let { view.get(it) as? View }
            fun observe(c:Any?) {
                if(c==null || Looper.myLooper()!=Looper.getMainLooper())return
                val v=target(c) ?: return
                val page=scope(context.get(c) as? Context) ?: scope(v.context) ?: return
                roots[v]=page
                apply(v,page)
            }
            // Release before native recycle: the pooled root might become a
            // shopping detail dialog, which must never inherit our visibility.
            val recycleOk=audit.attempt("same-product-entrance-recycle",recycle.toGenericString()) {
                NativeHookRegistrar.install(module,recycle,"xh_same_product_recycle",Hooker { chain ->
                        if(Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run(OWNER) {
                            target(chain.thisObject)?.let { v->release(v);roots.remove(v) }
                        }
                        chain.proceed()
                    })
            }
            if(!recycleOk)return@runCatching
            val emitOk=audit.attempt("same-product-entrance-host",emit.toGenericString()) {
                NativeHookRegistrar.install(module,emit,"xh_same_product_entrance",Hooker { chain ->
                        // Preserve the native reducer, render and cleanup protocol.
                        // Hide the whole host before the next frame is drawn.
                        val result=chain.proceed()
                        if(Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run(OWNER) {
                            observe(chain.thisObject?.let { parent.get(it) })
                        }
                        result
                    })
            }
            LogUtil.info("搜同款热点合同 entrance=$emitOk recycle=$recycleOk")
        }.onFailure { LogUtil.warn("搜同款热点合同不可用 "+it.javaClass.simpleName) }
    }
}
