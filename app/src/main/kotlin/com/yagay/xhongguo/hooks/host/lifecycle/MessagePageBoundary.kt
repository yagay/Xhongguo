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
    private data class Launch(val task:Int,val target:String,val at:Long)
    private val pending=ArrayDeque<Launch>()
    private val descendants=WeakIdentityStore<Activity,Unit>()
    private fun web(name:String)=name.substringAfterLast('.').endsWith("WebViewActivity")
    fun beforeLaunch(source:Activity?,intent:android.content.Intent?) {
        if(source==null || intent==null || !protected(source))return
        val target=intent.component ?: runCatching { intent.resolveActivity(source.packageManager) }.getOrNull() ?:return
        if(target.packageName!=source.packageName || !web(target.className))return
        val now=android.os.SystemClock.uptimeMillis()
        pending.removeAll { now-it.at !in 0L..15000L }
        if(pending.size>=16)pending.removeFirst()
        if(pending.none { it.task==source.taskId && it.target==target.className })pending.addLast(Launch(source.taskId,target.className,now))
        LogUtil.info("消息业务保护: web detail launch "+target.className)
    }
    // Business protection is not a general WebView exclusion. Generic web
    // hosts keep normal features unless entered from a confirmed message owner.
    fun protectedName(name:String)=packages.any { name.startsWith(it) }
    fun observedName(name:String)=protectedName(name) || (name.startsWith("com.dragon.read.") && web(name))
    fun observed(owner:Activity?):Boolean {
        if(protected(owner))return true
        return generateSequence<Class<*>>(owner?.javaClass ?: return false) { it.superclass }.any { observedName(it.name) }
    }
    fun protected(owner:Activity?):Boolean {
        if(owner!=null && descendants.containsKey(owner))return true
        var type:Class<*>?=owner?.javaClass
        while(type!=null) {
            if(protectedName(type.name))return true
            type=type.superclass
        }
        return false
    }
    fun protectedView(view:android.view.View?,foreground:Activity?):Boolean {
        val owner=view?.let { activity(it.context) }
        return if(owner!=null)protected(owner) else protected(foreground)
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
        val now=android.os.SystemClock.uptimeMillis()
        pending.removeAll { now-it.at !in 0L..15000L }
        val ticket=pending.firstOrNull { owner.taskId==it.task && owner.javaClass.name==it.target }
        if(ticket!=null) { descendants[owner]=Unit;pending.remove(ticket) }
        if(protected(owner))LogUtil.info("消息业务保护: "+stage+" owner="+owner.javaClass.name+" global-cleanup=excluded")
    }
    fun left(owner:Activity) {
        if(protected(owner))LogUtil.info("消息业务保护: destroy owner="+owner.javaClass.name)
        descendants.remove(owner)
    }
}
