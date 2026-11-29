package com.yagay.xhongguo.hooks

import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import java.util.WeakHashMap

/** Both native forms of ShortSeriesRightView: legacy View and 74767 manager.
 * Track its actual initialized FrameLayout; do not discover a root by dimensions. */
internal object NativeRightControls {
    const val TYPE="com.dragon.read.component.shortvideo.impl.rightview.ShortSeriesRightView"
    private val roots=WeakHashMap<View,Boolean>()
    fun isRoot(v:View)=NativeMetadataAccess.extendsType(v.javaClass,TYPE) ||
        (Looper.myLooper()==Looper.getMainLooper() && roots.containsKey(v))
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit) {
        runCatching {
            val owner=Class.forName(TYPE,false,loader)
            if(View::class.java.isAssignableFrom(owner))return
            val root=ContractResolver.typedField(owner,FrameLayout::class.java) ?: return
            val constructors=owner.declaredConstructors.filter { c->
                c.parameterTypes.toList()==listOf(android.content.Context::class.java,Boolean::class.javaPrimitiveType)
            }
            val ctor=constructors.singleOrNull() ?: return
            fun observe(value:Any?) {
                if(value==null || !owner.isInstance(value) || Looper.myLooper()!=Looper.getMainLooper())return
                FeatureFaultGuard.run("right-controls-root") {
                    val view=root.get(value) as? FrameLayout ?: return@run
                    if(roots.put(view,true)==null)
                        LogUtil.info("播放器右侧: 原生管理器容器已注册 "+view.javaClass.name)
                }
            }
            audit.attempt("right-control-manager",ctor.toGenericString()) {
                module.hook(ctor).setId("xh_right_control_manager")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->val result=chain.proceed();observe(chain.thisObject);result })
            }
            // Native callback covers a reattached or rebuilt container.
            val attach=owner.declaredMethods.singleOrNull { it.name=="onAttachedToWindow" &&
                HookBindingAudit.instanceVoid(it) }
            if(attach!=null)audit.attempt("right-control-manager-attach",attach.toGenericString()) {
                module.hook(attach).setId("xh_right_control_manager_attach")
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(Hooker { chain->val result=chain.proceed();observe(chain.thisObject);result })
            }
        }.onFailure { LogUtil.warn("播放器右侧管理器合同未绑定 "+it.javaClass.simpleName) }
    }
}
