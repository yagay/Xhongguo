package com.yagay.xhongguo.hooks

import android.graphics.SurfaceTexture
import android.os.Looper
import android.view.TextureView
import android.view.View
import com.yagay.xhongguo.MainHook
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Native renderer observation follows the concrete view and its installed listener. */
internal class NativeRendererObservers(
    private val module: MainHook,
    private val audit: HookBindingAudit,
    private val measured: (View,View,Int,Int) -> Unit,
    private val watching: () -> Boolean,
    private val frame: (View,Any,SurfaceTexture) -> Unit
) {
    private val measuredViews=WeakIdentityStore<View,Unit>()
    private val listenerViews=WeakIdentityStore<Any,WeakIdentityStore<TextureView,Unit>>()
    private val registered=HashSet<Method>()
    private val frameMethods=HashMap<Class<*>,Method>()

    fun observeMeasure(view: View) {
        if (!onMain() || measuredViews[view]!=null) return
        val method=runCatching { view.javaClass.getDeclaredMethod("onMeasure",Integer.TYPE,Integer.TYPE) }.getOrNull() ?: return
        if(!concrete(method))return
        if(method !in registered) {
            val bound=audit.observers.observe(module,method,"render-measure-native") { chain ->
                val candidate=chain.thisObject as? View
                val width=chain.getArg(0) as? Int
                val height=chain.getArg(1) as? Int
                val parent=candidate?.parent as? View
                if(!onMain() || candidate==null || parent==null || measuredViews[candidate]==null || width==null || height==null) null
                else ({
                    if(candidate.parent===parent && measuredViews[candidate]!=null &&
                        View.MeasureSpec.getSize(width)>0 && View.MeasureSpec.getSize(height)>0)
                        measured(candidate,parent,width,height)
                    Unit
                })
            }
            if(!bound)return
            registered.add(method)
        }
        measuredViews[view]=Unit
    }

    fun observeFrames(view: TextureView): RenderVerificationController.FrameSource? {
        if(!onMain())return null
        val listener=view.surfaceTextureListener ?: return null
        val surface=view.surfaceTexture ?: return null
        val listenerType=listener.javaClass
        val method=frameMethods[listenerType] ?: runCatching {
            listener.javaClass.getMethod("onSurfaceTextureUpdated",SurfaceTexture::class.java)
        }.getOrNull() ?: return null
        if(!concrete(method))return null
        if(method !in registered) {
            val bound=audit.observers.observeAfter(module,method,"native-mini-frame-observe","xh_native_mini_frame") { chain,_->
                if(!onMain() || !watching())return@observeAfter
                val source=chain.thisObject ?: return@observeAfter
                val updated=chain.getArg(0) as? SurfaceTexture ?: return@observeAfter
                val target=listenerViews[source]?.keys()?.singleOrNull { candidate ->
                    candidate.surfaceTextureListener===source && candidate.surfaceTexture===updated
                } ?: return@observeAfter
                frame(target,source,updated)
            }
            if(!bound)return null
            registered.add(method)
        }
        frameMethods[listenerType]=method
        val targets=listenerViews[listener] ?: WeakIdentityStore<TextureView,Unit>().also { listenerViews[listener]=it }
        targets[view]=Unit
        return RenderVerificationController.FrameSource(listener,surface)
    }

    private fun concrete(method:Method)=method.returnType==Void.TYPE && !Modifier.isStatic(method.modifiers) &&
        !Modifier.isAbstract(method.modifiers) && !method.isBridge && !method.isSynthetic

    private fun onMain()=Looper.myLooper()==Looper.getMainLooper()
}
