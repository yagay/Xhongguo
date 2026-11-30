package com.yagay.xhongguo.hooks

import android.app.Activity
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method

/** Cache only reflection members, never the live window list or Activity. */
internal object NativeWindowRoots {
    private data class Contract(val instance:Method,val views:Field)
    @Volatile private var cached:Contract?=null
    private fun contract():Contract? {
        cached?.let { return it }
        return runCatching {
            val type=Class.forName("android.view.WindowManagerGlobal")
            Contract(type.getMethod("getInstance"),type.getDeclaredField("mViews").apply { isAccessible=true })
        }.getOrNull()?.also { cached=it }
    }
    fun collect(activity:Activity?):MutableList<View> {
        val roots=mutableListOf<View>()
        runCatching {
            val c=contract() ?: return@runCatching
            val views=c.views.get(c.instance.invoke(null)) as? List<*> ?: return@runCatching
            roots.addAll(views.toList().filterIsInstance<View>())
        }
        runCatching {
            val decor=activity?.window?.decorView
            if(decor!=null && roots.none { it===decor })roots.add(decor)
        }
        return roots
    }
}
