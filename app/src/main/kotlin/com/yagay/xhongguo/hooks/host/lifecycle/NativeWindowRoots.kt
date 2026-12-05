package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.IBinder
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method

/** Cache only reflection members, never the live window list or Activity. */
internal object NativeWindowRoots {
    private data class Contract(val instance:Method,val views:Field)
    private data class RootEvidence(val root:View,val owner:Activity?,val token:IBinder?)
    @Volatile private var cached:Contract?=null
    private fun contract():Contract? {
        cached?.let { return it }
        return runCatching {
            val type=Class.forName("android.view.WindowManagerGlobal")
            Contract(type.getMethod("getInstance"),type.getDeclaredField("mViews").apply { isAccessible=true })
        }.getOrNull()?.also { cached=it }
    }
    private fun ownerOf(view:View):Activity? {
        var context:Context?=view.context
        repeat(12) {
            val current=context
            if(current is Activity)return current
            if(current !is ContextWrapper)return null
            val base=current.baseContext
            if(base===current)return null
            context=base
        }
        return null
    }
    /** Hot callbacks must not claim a foreign Activity's view while the
     * former page is still the current cleanup owner. For unrecognized
     * overlays, defer to the settled window inventory instead of scanning
     * WindowManagerGlobal on every setter. */
    fun acceptsHotView(activity:Activity?,view:View):Boolean {
        if(activity==null || activity.isDestroyed || activity.isFinishing)return false
        return runCatching {
            val root=view.rootView
            val decor=activity.window.peekDecorView() ?: return@runCatching false
            val viewOwner=ownerOf(view)
            val rootOwner=ownerOf(root)
            if(viewOwner!=null && viewOwner!==activity || rootOwner!=null && rootOwner!==activity)
                return@runCatching false
            if(root===decor || rootOwner===activity || viewOwner===activity)return@runCatching true
            val ownerToken=decor.applicationWindowToken ?: return@runCatching false
            view.isAttachedToWindow && root.applicationWindowToken===ownerToken
        }.getOrDefault(false)
    }
    fun collect(activity:Activity?):MutableList<View> {
        val roots=mutableListOf<View>()
        runCatching {
            val c=contract() ?: return@runCatching
            val views=c.views.get(c.instance.invoke(null)) as? List<*> ?: return@runCatching
            roots.addAll(views.toList().filterIsInstance<View>())
        }
        if(activity==null)return roots
        val decor=runCatching { activity.window.decorView }.getOrNull()
        if(decor!=null && roots.none { it===decor })roots.add(decor)
        val contexts=roots.map { root->
            RootEvidence(root,runCatching { ownerOf(root) }.getOrNull(),runCatching { root.applicationWindowToken }.getOrNull())
        }
        val ownerToken=contexts.firstOrNull { it.root===decor }?.token
        val foreignTokens=contexts.mapNotNull { (_,owner,token)->if(owner!=null && owner!==activity)token else null }
        return contexts.mapNotNullTo(mutableListOf()) { (root,owner,token)->
            root.takeIf { WindowRootOwnership.belongs(activity,owner,root===decor,token,ownerToken,foreignTokens) }
        }
    }
}
