package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** Native background flag lease. Restore only the exact host changed by us,
 * never apply an old host's baseline to a replacement layer. */
internal class NativeBackgroundAllowance {
    private val observed=WeakNativeRegistry<Boolean>()
    private var host=WeakReference<Any>(null)
    private var baseline:Boolean?=null
    private val writing=ThreadLocal<Boolean>()
    val applied get()=host.get()!=null
    fun observe(candidate:Any?,value:Boolean?) {
        if(candidate==null || value==null || writing.get()==true)return
        observed.touch(candidate) { value }
        if(host.get()===candidate)baseline=value
    }
    private fun write(target:Any,value:Boolean):Boolean {
        val method=ContractResolver.method(target.javaClass,"setCanPlayBackground","void","boolean") ?: return false
        if(!HookBindingAudit.instanceVoid(method,"boolean"))return false
        val prior=writing.get();writing.set(true)
        return try {
            method.invoke(target,value)
            LogUtil.incr("systemMediaNativeBackgroundFlag")
            LogUtil.info("系统媒体: 原生 setCanPlayBackground($value) 已调用")
            true
        } catch(e:Throwable) {
            LogUtil.warn("系统媒体: 原生后台播放开关不可用 "+e.javaClass.simpleName)
            false
        } finally { if(prior==null)writing.remove() else writing.set(prior) }
    }
    fun apply(candidate:Any) {
        if(host.get()===candidate)return
        restore()
        val original=observed.snapshot().lastOrNull { it.first===candidate }?.second ?: return
        // Without a verified baseline there is no reversible mutation.
        if(original || !write(candidate,true))return
        host=WeakReference(candidate);baseline=original
    }
    fun restore() {
        val target=host.get()
        val original=baseline
        host.clear();baseline=null
        if(target!=null && original!=null)write(target,original)
    }
    fun clearEvidence() { restore();observed.clear() }
}
