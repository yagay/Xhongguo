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

/** 74767: the entrance controller owns the overlay Lynx host; the same
 * host class is also pooled for product detail dialogs. Track only the
 * entrance session, never the pooled class globally or individual labels. */
internal object SameProductHotspots {
    private const val OWNER="same-product-hotspots"
    private const val HEADER="com.dragon.read.component.shortvideo.impl.infoheader."
    private const val SEED="com.dragon.read.component.shortvideo.impl.sameproduct.aiseed."
    private val main=Handler(Looper.getMainLooper())
    @Volatile private var selected=emptySet<Scope>()
    private val roots=WeakHashMap<View,Scope>()
    private val hidden=WeakHashMap<View,Boolean>()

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
        if(hidden.remove(v)==true)ViewMutationRegistry.release(v,OWNER) { value->if(v.visibility!=value)v.visibility=value }
    }
    private fun apply(v:View,scope:Scope) {
        if(scope !in selected) { release(v);return }
        if(hidden.put(v,true)==null) {
            ViewMutationRegistry.hide(v,OWNER) { value->if(v.visibility!=value)v.visibility=value }
            FeatureTrace.feature(PlayerControlPolicy.Option(scope,Item.SAME_PRODUCT_HOTSPOTS).key,
                Stage.APPLIED,"native entrance session host")
            LogUtil.info("搜同款热点已清理 scope="+scope.name+" root="+v.javaClass.name)
        }
    }
    fun install(module:MainHook,loader:ClassLoader,pkg:String,version:String?,audit:HookBindingAudit) {
        if(pkg!=TargetNames.CN_PACKAGE || version!="7.4.7.67")return
        runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val observer=load(HEADER+"EcomAiSeedEntranceController\$subscribeState\$1\$a")
            val controller=load(HEADER+"l")
            val session=load(HEADER+"l\$b")
            val root=load(SEED+"i0")
            val continuation=load("kotlin.coroutines.Continuation")
            require(FrameLayout::class.java.isAssignableFrom(root))
            fun field(owner:Class<*>,name:String,type:Class<*>)=owner.getDeclaredField(name).apply {
                require(this.type==type && !Modifier.isStatic(modifiers));isAccessible=true
            }
            val parent=field(observer,"b",controller)
            val context=field(controller,"a",Context::class.java)
            val current=field(controller,"h",session)
            val view=field(session,"b",root)
            fun target(c:Any?):View?=c?.let { current.get(it) }?.let { view.get(it) as? View }
            fun observe(c:Any?) {
                if(c==null || Looper.myLooper()!=Looper.getMainLooper())return
                val v=target(c) ?: return
                val page=scope(context.get(c) as? Context) ?: scope(v.context) ?: return
                roots[v]=page
                apply(v,page)
            }
            val recycle=controller.getDeclaredMethod("m",Boolean::class.javaPrimitiveType!!).apply {
                require(returnType==Void.TYPE && !Modifier.isStatic(modifiers));isAccessible=true
            }
            val emit=observer.getDeclaredMethod("emit",Any::class.java,continuation).apply {
                require(returnType==Any::class.java && !Modifier.isStatic(modifiers));isAccessible=true
            }
            // Release before native recycle: the pooled root might become a
            // shopping detail dialog, which must never inherit our visibility.
            val recycleOk=audit.attempt("same-product-entrance-recycle",recycle.toGenericString()) {
                module.hook(recycle).setId("xh_same_product_recycle")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
                        if(Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run(OWNER) {
                            target(chain.thisObject)?.let { v->release(v);roots.remove(v) }
                        }
                        chain.proceed()
                    })
            }
            if(!recycleOk)return@runCatching
            val emitOk=audit.attempt("same-product-entrance-host",emit.toGenericString()) {
                module.hook(emit).setId("xh_same_product_entrance")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain ->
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
