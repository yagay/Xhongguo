package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import com.yagay.xhongguo.LogUtil

/** Message and IM business screens are not cleanup surfaces.
 * Match stable package/host roles; never inspect message text or account data. */
internal object MessagePageBoundary {
    private val packages=listOf(
        "com.dragon.read.component.biz.messagecenter.",
        "com.dragon.read.component.biz.impl.mine.mymessage.",
        "com.dragon.read.component.biz.im.impl.host."
    )
    fun protectedName(name:String)=packages.any { name.startsWith(it) }
    fun protected(owner:Activity?):Boolean {
        var type:Class<*>?=owner?.javaClass
        while(type!=null) {
            if(protectedName(type.name))return true
            type=type.superclass
        }
        return false
    }
    fun activity(context:Context):Activity? {
        var cursor:Context?=context
        repeat(12) {
            val c=cursor ?: return null
            if(c is Activity)return c
            val next=(c as? ContextWrapper)?.baseContext ?: return null
            if(next===c)return null
            cursor=next
        }
        return null
    }
    fun entered(owner:Activity,stage:String) {
        if(protected(owner))LogUtil.info("消息业务保护: "+stage+" owner="+owner.javaClass.name+" global-cleanup=excluded")
    }
    fun left(owner:Activity) {
        if(protected(owner))LogUtil.info("消息业务保护: destroy owner="+owner.javaClass.name)
    }
}
