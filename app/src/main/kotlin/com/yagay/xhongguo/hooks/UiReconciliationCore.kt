package com.yagay.xhongguo.hooks

/** Pure settings-to-rule activation, used by all native UI observation paths. */
internal object UiRuleActivation {
    fun mask(master:Boolean,paused:Boolean,restoreOnPause:Boolean,controls:Boolean,toolbar:Boolean,
             progress:Boolean,refresh:Boolean):Int {
        if(!master)return 0
        val clean=!(restoreOnPause && paused)
        return (if(clean && controls)LegacyUiRules.QUICK else 0) or
            (if(refresh)LegacyUiRules.REFRESH else 0) or
            (if(clean && toolbar)LegacyUiRules.TOOLBAR else 0) or
            (if(clean && progress)LegacyUiRules.PROGRESS else 0)
    }
}

/** Ordered feature reconciliation, isolated from Android view implementation.
 * A pass is bound to one owner and is never resumed against another Activity. */
internal class UiReconciliationCore<O:Any>(private val current:()->O?,
    private val valid:(O)->Boolean,private val isolate:(String,()->Unit)->Unit) {
    data class Port<O:Any>(val id:String,val run:(O)->Unit)
    fun run(owner:O,ports:List<Port<O>>,revision:()->Boolean={true}) {
        for(port in ports) {
            if(current()!==owner || !valid(owner) || !revision())return
            isolate(port.id) {
                if(current()===owner && valid(owner) && revision())port.run(owner)
            }
        }
    }
}
