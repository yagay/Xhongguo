package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import java.lang.reflect.Modifier

/** 74767 classes2.dex: qg3.a is ApplyBrightnessAction; og3.h.a(List)
 * dispatches it alongside unrelated OLED appearance actions. Deliberately
 * restrict this exact APK binding; never intercept global brightness APIs. */
internal object NativeOledActions {
    fun install(module:MainHook,loader:ClassLoader,version:String?,versionCode:Long,
                audit:HookBindingAudit,enabled:()->Boolean):Boolean {
        if(version!="7.4.7.67" || versionCode!=74767L)return false
        val action=Class.forName("qg3.a",false,loader)
        val dispatcher=Class.forName("og3.h",false,loader)
        action.getDeclaredConstructor(String::class.java,Int::class.javaPrimitiveType!!)
        require(action.getDeclaredField("a").type==String::class.java)
        require(action.getDeclaredField("b").type==Int::class.javaPrimitiveType)
        val method=dispatcher.getDeclaredMethod("a",List::class.java)
        require(method.returnType==Void.TYPE && !Modifier.isStatic(method.modifiers) && !Modifier.isAbstract(method.modifiers))
        return NativeHookRegistrar(module,audit).exact(method,"oledBrightBlock","xh_current_oled_actions") { chain->
            val replacement=if(enabled()) FeatureFaultGuard.prepare("oled-action-filter") {
                val original=chain.getArg(0) as? List<*> ?: return@prepare null
                val remaining=original.filterNot { action.isInstance(it) }
                if(remaining.size==original.size)null else ArrayList(remaining)
            } else null
            if(replacement==null)chain.proceed() else {
                LogUtil.incr("oledBrightBlock")
                chain.proceed(arrayOf<Any?>(replacement))
            }
        }
    }
}
