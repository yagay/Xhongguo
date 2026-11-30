package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil

/** One reversible boolean lease shared with the native no-Surface path.
 * A failed native restoration is retained and blocks replacement mutation. */
internal class NativeBackgroundAllowance {
    private val observed=WeakIdentityStore<Any,Boolean>()
    private val lease=ReversibleSurfaceLease()
    private val writing=ThreadLocal<Boolean>()
    private val main=Handler(Looper.getMainLooper())
    private var retryBudget=0
    private var retryPending=false
    private var retryEpoch=0L
    private var clearAfterRestore=false
    val applied get()=lease.wrapper!=null
    fun observe(candidate:Any?,value:Boolean?) {
        if(candidate==null || value==null || writing.get()==true)return
        observed[candidate]=value
    }
    private fun write(target:Any,value:Boolean) {
        val method=ContractResolver.method(target.javaClass,"setCanPlayBackground","void","boolean")
        require(method!=null && HookBindingAudit.instanceVoid(method,"boolean"))
        val prior=writing.get();writing.set(true)
        try {
            method.invoke(target,value)
            LogUtil.incr("systemMediaNativeBackgroundFlag")
            LogUtil.info("系统媒体: 原生 setCanPlayBackground($value) 已调用")
        } finally { if(prior==null)writing.remove() else writing.set(prior) }
    }
    fun apply(candidate:Any) {
        if(Looper.myLooper()!=main.looper)return
        if(lease.wrapper===candidate)return
        if(!restoreNow()) { scheduleRetry();return }
        val original=observed[candidate] ?: return
        if(original)return
        retryBudget=0
        runCatching { lease.bind(candidate,{original},::write,{ it===candidate }) }
            .onFailure {
                LogUtil.warn("系统媒体: 原生后台开关失败 "+it.javaClass.simpleName)
                restore()
            }
    }
    private fun restoreNow():Boolean {
        return runCatching {
            lease.wrapper?.let { target-> observed[target]?.let { lease.updateBaseline(target,it) } }
            lease.restore(::write,{true})
            retryBudget=0
            retryEpoch++;retryPending=false
            if(clearAfterRestore) { clearAfterRestore=false;observed.clear() }
            true
        }.onFailure { LogUtil.warn("系统媒体: 后台标记恢复未确认 "+it.javaClass.simpleName) }.getOrDefault(false)
    }
    private fun scheduleRetry() {
        if(retryPending || retryBudget>=4)return
        retryPending=true;retryBudget++
        val epoch=retryEpoch
        main.postDelayed({
            if(epoch!=retryEpoch)return@postDelayed
            retryPending=false
            if(!restoreNow())scheduleRetry()
        },250L)
    }
    fun restore() {
        if(Looper.myLooper()!=main.looper) { main.post { restore() };return }
        if(!restoreNow())scheduleRetry()
    }
    fun clearEvidence() {
        if(Looper.myLooper()!=main.looper) { main.post { clearEvidence() };return }
        clearAfterRestore=true
        restore()
    }
}
