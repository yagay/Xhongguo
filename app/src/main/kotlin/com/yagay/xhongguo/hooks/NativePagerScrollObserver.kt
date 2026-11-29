package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Observe the actual host ViewPager2's registered scroll listener. No new
 * listener objects, no gesture interception, no version-name or obfuscated
 * class-name dependency. Each fallback resolves independently. */
internal object NativePagerScrollObserver {
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,foreground:()->Activity?) {
        fun load(name:String)=Class.forName(name,false,loader)
        try {
            val pager=load("androidx.viewpager2.widget.ViewPager2")
            val rv=load("androidx.recyclerview.widget.RecyclerView")
            val listener=load("androidx.recyclerview.widget.RecyclerView\$OnScrollListener")
            val orientation=pager.methods.singleOrNull {
                it.name=="getOrientation" && it.parameterCount==0 && it.returnType==Integer.TYPE
            } ?: pager.getDeclaredMethod("getOrientation").apply { isAccessible=true;require(returnType==Integer.TYPE) }
            fun observe(view:View?,state:Int?) {
                if(view==null || state==null || state !in 0..2 || Looper.myLooper()!=Looper.getMainLooper())return
                val owner=foreground() ?: return
                if(!owner.hasWindowFocus() ||
                    NativeBusinessResolver.knownPage(owner.javaClass)==NativeBusinessResolver.Page.UNKNOWN)return
                val parent=view.parent ?: return
                if(!pager.isInstance(parent) || orientation.invoke(parent)!=1)return
                if(view.rootView!==owner.window.decorView.rootView)return
                UiWorkBudget.scrollState(view,owner,state)
                PagerMotionTrace.state(view,state)
            }
            fun hook(method:Method,callback:Boolean):Boolean {
                require(method.returnType==Void.TYPE && !Modifier.isStatic(method.modifiers) &&
                    !Modifier.isAbstract(method.modifiers))
                method.isAccessible=true
                return audit.attempt("vertical-pager-scroll-budget",method.toGenericString()) {
                    module.hook(method).setId("xh_vertical_pager_"+method.name)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept(Hooker { chain->
                            FeatureFaultGuard.run("vertical-pager-scroll-budget") {
                                observe(if(callback)chain.getArg(0) as? View else chain.thisObject as? View,
                                    chain.getArg(if(callback)1 else 0) as? Int)
                            }
                            chain.proceed()
                        })
                }
            }
            val types=pager.declaredFields.filter { !Modifier.isStatic(it.modifiers) &&
                listener.isAssignableFrom(it.type) && it.type!=listener }.map { it.type }.distinct()
            val callbacks=types.mapNotNull { type->runCatching {
                type.getDeclaredMethod("onScrollStateChanged",rv,Integer.TYPE)
            }.getOrNull() }
            val primary=callbacks.singleOrNull()
            var bound=false
            if(primary!=null)bound=runCatching { hook(primary,true) }.onFailure {
                LogUtil.warn("滑动监听回调绑定失败 "+it)
            }.getOrDefault(false)
            if(!bound)for(name in listOf("setScrollState","dispatchOnScrollStateChanged")) {
                val method=runCatching { rv.getDeclaredMethod(name,Integer.TYPE) }.onFailure {
                    LogUtil.warn("滑动备用合同缺失 "+name+" "+it)
                }.getOrNull() ?: continue
                if(runCatching { hook(method,false) }.getOrDefault(false)) { bound=true;break }
            }
            val traceBound=if(primary!=null)runCatching {
                val m=primary.declaringClass.getDeclaredMethod("onScrolled",rv,Integer.TYPE,Integer.TYPE)
                require(m.returnType==Void.TYPE && !Modifier.isStatic(m.modifiers))
                m.isAccessible=true
                audit.attempt("vertical-pager-motion-trace",m.toGenericString()) {
                    module.hook(m).setId("xh_vertical_pager_motion_trace")
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(Hooker { chain->
                            val view=chain.getArg(0) as? View
                            if(view!=null && Looper.myLooper()==Looper.getMainLooper())
                                PagerMotionTrace.scrolled(view,chain.getArg(2) as? Int ?: 0)
                            chain.proceed()
                        })
                }
            }.getOrDefault(false) else false
            LogUtil.info("竖屏滑动合同 registered=$bound nativeListener="+(primary?.toGenericString() ?: "none")+" motionTrace=$traceBound touchFallback=true")
        } catch(e:Throwable) {
            LogUtil.warn("竖屏滑动合同未注册 "+e+"; touchFallback=true")
        }
    }
}
