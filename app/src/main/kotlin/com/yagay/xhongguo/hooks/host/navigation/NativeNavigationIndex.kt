package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.lang.ref.WeakReference

/** One native bottom-navigation host lookup. Geometry and labels are always
 * verified live; the short candidate cache only avoids walking the same tree
 * for a touch/click pair. No cached view keeps an Activity alive. */
internal object NativeNavigationIndex {
    val labels=setOf("首页","剧场","商城","赚钱","我的")
    private var owner=WeakReference<Activity>(null)
    private var root=WeakReference<ViewGroup>(null)
    private data class Label(val view:WeakReference<View>,val text:String)
    private var candidates=emptyList<Label>()
    private var scannedAt=0L
    private fun label(v:View):String?=(v as? TextView)?.text?.toString()?.trim()
        ?: v.contentDescription?.toString()?.trim()
    private fun belongs(v:View,r:View)=UiTraversalEngine.contains(r,v)
    fun resolve(a:Activity,discover:()->ViewGroup?):ViewGroup? {
        root.get()?.takeIf { owner.get()===a && it.isAttachedToWindow &&
            it.rootView===a.window.decorView.rootView && !it.isLayoutRequested }?.let { return it }
        val found=discover()
        owner=WeakReference(a);root=WeakReference(found)
        candidates=emptyList();scannedAt=0L
        return found
    }
    fun clear(a:Activity?) {
        if(a==null || owner.get()===a) {
            owner.clear();root.clear();candidates=emptyList();scannedAt=0L
        }
    }
    fun visibleLabels(bar:ViewGroup):List<Pair<View,String>> {
        val native=NativeBottomTabCleaner.labels(bar)
        if(native.isNotEmpty())return native.filter { it.first.isShown }
        val now=SystemClock.uptimeMillis()
        if(root.get()===bar && !bar.isLayoutRequested && now-scannedAt in 0..200L &&
            candidates.isNotEmpty()) {
            val live=candidates.mapNotNull { entry->
                entry.view.get()?.takeIf { it.isShown && belongs(it,bar) && label(it)==entry.text }?.let { it to entry.text }
            }
            if(live.size==candidates.size)return live
        }
        val found=ArrayList<Pair<View,String>>()
        fun walk(v:View,depth:Int) {
            if(depth>16 || !v.isShown)return
            val text=label(v)
            if(text in labels && text!=null)found.add(v to text)
            for(child in UiTraversalEngine.childList(v))walk(child,depth+1)
        }
        walk(bar,0)
        if(root.get()===bar) {
            candidates=found.map { Label(WeakReference(it.first),it.second) };scannedAt=now
        }
        return found
    }
}
