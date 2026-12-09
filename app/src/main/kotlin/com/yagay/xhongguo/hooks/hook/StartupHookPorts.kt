package com.yagay.xhongguo.hooks

import android.os.Handler
import com.yagay.xhongguo.LogUtil

/** Independent startup ports. A missing contract is retryable but not guessed. */
internal class StartupHookPorts(private val handler:Handler,private val audit:HookBindingAudit) {
    private data class Port(val ready:(()->Boolean)?,val work:()->Unit)
    private val pending=linkedMapOf<String,Port>()
    private val delays=longArrayOf(350L,1500L,4000L)
    private var armed=false
    private fun run(id:String,port:Port) {
        val result=HookPortResult.execute("startup:$id",audit,port.ready,port.work)
        if(result.retry) {
            pending[id]=port
            LogUtil.warn("启动 Hook 待重试: $id ${result.detail}")
        } else pending.remove(id)
    }
    fun port(id:String,work:()->Unit)=run(id,Port(null,work))
    fun port(id:String,ready:()->Boolean,work:()->Unit)=run(id,Port(ready,work))
    /** DEX publication may complete after the bounded startup window. Retry only
     * still-pending ports with explicit readiness; the registrar prevents duplicates. */
    fun retryDiscovered() {
        for((id,port) in pending.toList())if(port.ready!=null)run(id,port)
    }
    fun finish(updated:()->Unit) {
        if(armed || pending.isEmpty())return
        armed=true
        fun schedule(index:Int) {
            if(index>=delays.size || pending.isEmpty()) {
                armed=false
                if(pending.isNotEmpty())LogUtil.warn("启动 Hook 重试结束，未完成: "+pending.keys.joinToString())
                return
            }
            handler.postDelayed({
                for((id,port) in pending.toList())run(id,port)
                runCatching(updated).onFailure { LogUtil.warn("启动 Hook 状态刷新失败: "+it.message) }
                schedule(index+1)
            },delays[index])
        }
        schedule(0)
    }
}
