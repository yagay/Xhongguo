package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference

/** Only the native Tab objects determine role. Labels returned by this
 * facade are module-owned canonical names, never display text from the host. */
internal object NativeNavigationIndex {
    val labels=setOf("首页","剧场","商城","赚钱","我的")
    private var owner=WeakReference<Activity>(null)
    private var root=WeakReference<ViewGroup>(null)
    fun resolve(a:Activity,discover:()->ViewGroup?):ViewGroup? {
        root.get()?.takeIf { owner.get()===a && it.isAttachedToWindow &&
            it.rootView===a.window.decorView.rootView && !it.isLayoutRequested }?.let { return it }
        val found=discover()
        owner=WeakReference(a);root=WeakReference(found)
        return found
    }
    fun clear(a:Activity?) {
        if(a==null || owner.get()===a) { owner.clear();root.clear() }
    }
    fun nativeButtons(bar:ViewGroup):List<Pair<View,String>> {
        val direct=NativeBottomTabCleaner.labels(bar)
        if(direct.isNotEmpty())return direct
        val native=UiTraversalEngine.collect(bar,128).filterIsInstance<ViewGroup>().filter {
            NativeMetadataAccess.extendsType(it.javaClass,"com.dragon.read.widget.BottomTabBarLayout")
        }.singleOrNull() ?:return emptyList()
        return NativeBottomTabCleaner.labels(native)
    }
    fun visibleLabels(bar:ViewGroup):List<Pair<View,String>> = nativeButtons(bar).filter { it.first.isShown }
}
