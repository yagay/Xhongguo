package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ui.SettingsSurface
import java.lang.ref.WeakReference

/**
 * Native menu handoff, not a new window. A click from the verified native
 * menu contract authorizes at most one dedicated, observed popup root.
 * Unknown full-screen Compose trees are never guessed or traversed as player UI.
 */
internal object NativeSettingsMenuHost {
    internal class Request(private val dismiss:()->Unit,val exact:ViewGroup?) {
        var mounted=false
        private var dismissed=false
        fun dismissOnce() {
            if(dismissed)return
            dismissed=true
            runCatching(dismiss).onFailure { LogUtil.error("官方菜单关闭失败",it) }
        }
    }
    private data class Candidate(val owner:WeakReference<Activity>,val root:WeakReference<View>)
    private val candidates=ArrayList<Candidate>()
    private var pending:Request?=null
    private var active:Session?=null
    fun request()=pending
    fun showing()=active?.container?.isAttachedToWindow==true
    fun observe(owner:Activity,root:View) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        candidates.removeAll { it.root.get()==null || it.owner.get()==null || it.root.get()===root }
        if(candidates.size>=8)candidates.removeAt(0)
        candidates.add(Candidate(WeakReference(owner),WeakReference(root)))
    }
    fun clearCandidates(){ candidates.clear() }
    fun ownerDestroyed(owner:Activity) {
        candidates.removeAll { it.owner.get()===owner }
        active?.takeIf { it.owner===owner }?.finish(true)
    }
    fun open(dismiss:()->Unit,exact:ViewGroup?=null,open:()->Unit) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        if(pending!=null || showing())return
        val req=Request(dismiss,exact)
        pending=req
        try { open() }
        catch(e:Throwable) { LogUtil.error("官方菜单设置交接失败",e) }
        finally {
            pending=null
            if(!req.mounted)req.dismissOnce()
        }
    }
    private fun isDescendant(view:View,ancestor:View):Boolean {
        var v:View?=view
        repeat(32) {
            if(v===ancestor)return true
            v=v?.parent as? View ?: return false
        }
        return false
    }
    private fun dedicated(owner:Activity,root:View):Boolean {
        val decor=owner.window.decorView
        return root.isAttachedToWindow && root.isShown && root.width>0 && root.height>0 &&
            root.windowToken!=null && decor.windowToken!=null &&
            root.windowToken!=decor.windowToken && !isDescendant(root,decor)
    }
    private fun compose(view:View):Boolean {
        var type:Class<*>?=view.javaClass
        while(type!=null) {
            if(type.name in setOf("androidx.compose.ui.platform.ComposeView","androidx.compose.ui.platform.AbstractComposeView",
                "androidx.compose.ui.platform.AndroidComposeView"))return true
            type=type.superclass
        }
        return false
    }
    private fun containsCompose(view:View,depth:Int=0):Boolean {
        if(compose(view))return true
        if(depth>=4 || view !is ViewGroup || view.childCount>8)return false
        return (0 until view.childCount).any { containsCompose(view.getChildAt(it),depth+1) }
    }
    private fun bounded(owner:Activity,view:View):Boolean {
        val decor=owner.window.decorView
        val a=IntArray(2);val b=IntArray(2)
        decor.getLocationOnScreen(a);view.getLocationOnScreen(b)
        return NativeMenuBounds.accept(decor.width,decor.height,view.width,view.height,b[1]-a[1])
    }
    private fun composeContainer(owner:Activity,root:View):FrameLayout? {
        val possible=linkedSetOf<FrameLayout>()
        fun inspect(v:View,depth:Int) {
            if(depth>5 || v !is ViewGroup || v.childCount>8 || !v.isShown)return
            if(v is FrameLayout && bounded(owner,v)) {
                val children=(0 until v.childCount).map(v::getChildAt).filter { it.visibility==View.VISIBLE }
                val child=children.singleOrNull()
                if(child!=null && child.width>=v.width*.9f && child.height>=v.height*.9f &&
                    containsCompose(child))possible.add(v)
            }
            for(i in 0 until v.childCount)inspect(v.getChildAt(i),depth+1)
        }
        inspect(root,0)
        // Nested wrappers for the same Compose tree: keep only the innermost.
        return possible.filter { outer->possible.none { inner->inner!==outer && isDescendant(inner,outer) } }.singleOrNull()
    }
    fun mount(owner:Activity,req:Request,build:(()->Unit)->SettingsSurface):Boolean {
        if(pending!==req || showing() || owner.isFinishing || owner.isDestroyed)return false
        val roots=candidates.mapNotNull { item->item.root.get()?.takeIf { item.owner.get()===owner && dedicated(owner,it) } }.distinct()
        val exact=req.exact
        val container:ViewGroup=if(exact!=null) {
            if(exact !is LinearLayout || !exact.isAttachedToWindow || !bounded(owner,exact) ||
                roots.none { isDescendant(exact,it) })return false
            exact
        } else {
            // Only the uniquely focused dedicated popup may be the source of
            // the verified Compose click; do not mount into unrelated popups.
            val focused=roots.filter { it.hasWindowFocus() }.singleOrNull() ?: return false
            composeContainer(owner,focused) ?: return false
        }
        val session=Session(owner,container,req)
        try {
            val surface=build { session.close() }
            session.attach(surface)
            active=session
            surface.restorePanelPosition()
            req.mounted=true
            LogUtil.info("设置面板: reused official "+(if(exact!=null)"legacy menu" else "Compose popup")+" container="+container.javaClass.name+
                " bounds="+container.width+"x"+container.height)
            LogUtil.incr("nativeSettingsContainerReused")
            return true
        } catch(e:Throwable) {
            session.finish(true);throw e
        }
    }
    private class Session(val owner:Activity,val container:ViewGroup,val request:Request) {
        private data class Original(val view:View,val visibility:Int,val accessibility:Int)
        private val originals=ArrayList<Original>()
        private var settings:SettingsSurface?=null
        private var overlay:View?=null
        private var originalHeight:Int?=null
        private var originalWidth:Int?=null
        private var done=false
        private val listener=object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v:View){}
            override fun onViewDetachedFromWindow(v:View){finish(true)}
        }
        fun attach(surface:SettingsSurface) {
            settings=surface
            val measuredHeight=container.height
            val measuredWidth=container.width
            val content=surface.view
            content.isClickable=true
            content.isFocusableInTouchMode=true
            val params=container.layoutParams
            originalHeight=params?.height;originalWidth=params?.width
            // Preserve the already measured official sheet size. Compose and
            // original content stay attached; no player view or window changes.
            if(params!=null && container is LinearLayout) {
                params.height=measuredHeight;params.width=measuredWidth
                container.layoutParams=params
            }
            for(i in 0 until container.childCount) {
                val child=container.getChildAt(i)
                originals.add(Original(child,child.visibility,child.importantForAccessibility))
                child.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                if(container is LinearLayout)child.visibility=View.GONE
            }
            overlay=content
            if(container is FrameLayout)container.addView(content,FrameLayout.LayoutParams(-1,-1))
            else container.addView(content,LinearLayout.LayoutParams(-1,-1))
            content.bringToFront()
            container.addOnAttachStateChangeListener(listener)
        }
        fun close() {
            // Let the official dismissal close its own window/animation.
            request.dismissOnce()
            if(!container.isAttachedToWindow)finish(true)
            else container.postDelayed({ if(!done && container.isAttachedToWindow)finish(true) },350L)
        }
        fun finish(restore:Boolean) {
            if(done)return
            done=true
            runCatching { settings?.savePanelPosition() }
            container.removeOnAttachStateChangeListener(listener)
            overlay?.let { if(it.parent===container)container.removeView(it) }
            if(restore) {
                originals.forEach { child->
                    child.view.visibility=child.visibility
                    child.view.importantForAccessibility=child.accessibility
                }
                container.layoutParams?.takeIf { container is LinearLayout }?.let { p->
                    originalHeight?.let { p.height=it };originalWidth?.let { p.width=it }
                    container.layoutParams=p
                }
            }
            originals.clear();overlay=null;settings=null
            if(active===this)active=null
        }
    }
}
internal object NativeMenuBounds {
    fun accept(hostWidth:Int,hostHeight:Int,width:Int,height:Int,top:Int):Boolean {
        if(hostWidth<=0 || hostHeight<=0 || width<=0 || height<=0)return false
        // Refuse full-screen, tiny, off-screen and floating unrelated surfaces.
        return width>=hostWidth*.65f && width<=hostWidth*1.02f &&
            height>=hostHeight*.20f && height<=hostHeight*.88f &&
            top>=0 && top+height<=hostHeight*1.02f
    }
}
