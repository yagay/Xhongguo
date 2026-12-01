package com.yagay.xhongguo.hooks

/** Registration is not effect evidence. Explicit readiness prevents a no-op
 * installer (including a missing native role) from being reported as bound. */
internal object HookPortResult {
    enum class State { REGISTERED, EXECUTED_UNCONFIRMED, WAITING, FAILED }
    data class Result(val state:State,val detail:String) {
        val retry get()=state!=State.REGISTERED
    }
    fun run(audit:HookBindingAudit?,ready:(()->Boolean)?,work:()->Unit):Result {
        val before=audit?.failureRevision()
        val physical=NativeHookRegistrar.failureRevision()
        val missing=audit?.missingRevision()
        return try {
            work()
            when {
                before!=audit?.failureRevision() || physical!=NativeHookRegistrar.failureRevision() -> Result(State.FAILED,"registration failed")
                ready?.invoke()==true -> Result(State.REGISTERED,"required registration present")
                missing!=audit?.missingRevision() -> Result(State.WAITING,"required registration incomplete; native signature missing")
                ready==null -> Result(State.EXECUTED_UNCONFIRMED,"installer returned; no explicit readiness")
                else -> Result(State.WAITING,"required role not yet bound")
            }
        } catch(error:Throwable) { Result(State.FAILED,error.javaClass.simpleName) }
    }
    fun report(id:String,result:Result) {
        val stage=when(result.state) {
            State.REGISTERED->com.yagay.xhongguo.FeatureTrace.Stage.REGISTERED
            State.EXECUTED_UNCONFIRMED->com.yagay.xhongguo.FeatureTrace.Stage.MISSING
            State.WAITING->com.yagay.xhongguo.FeatureTrace.Stage.MISSING
            State.FAILED->com.yagay.xhongguo.FeatureTrace.Stage.ERROR
        }
        runCatching { com.yagay.xhongguo.FeatureTrace.route(id,stage,result.detail) }
    }
}
