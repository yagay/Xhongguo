package com.yagay.xhongguo.hooks

/** A role's complete scan and live signature validation are independent of
 * unrelated roles. Prepare depends on selector; surface flag depends on exit. */
internal object DexRoleCache {
    enum class Outcome(val terminal:Boolean) {
        MATCHED(true), NO_MATCH(true), AMBIGUOUS(true), DEFERRED(false), ERROR(false)
    }
    fun outcome(failed:Boolean,valid:Boolean,candidates:Int,matched:Boolean):Outcome=when {
        failed->Outcome.ERROR
        !valid->Outcome.DEFERRED
        candidates==0->Outcome.NO_MATCH
        candidates>1->Outcome.AMBIGUOUS
        matched->Outcome.MATCHED
        else->Outcome.DEFERRED
    }
    val roles=setOf("gesture","popup","selector","controller","prepared","menu-layout","menu-entry","live-feed","live-raw","sidebar","model-binding","swipe-release","swipe-geometry","series-page","native-entry","series-exit","render-attach","renderer-modes","surface-flag","radio-mode","mine-shortcuts","main-drawer","feed-continuity","same-product-hotspots","extra-surface-output","feed-ad","pause-ad-request","native-settings-row","native-feed-manual-refresh",VideoShopEngineRead.ROUTE,NativeDownloadConfig.ROUTE,NativeTabSwitchContract.ROUTE,NativeTimelineContract.ROUTE,NativeOledActions.ROUTE,NativeEpisodeQueue.ROUTE)
    fun reusable(completed:Set<String>,invalid:Set<String>):Set<String> {
        var result=(completed intersect roles)-invalid
        if("selector" !in result)result=result-"controller"
        if("series-exit" !in result)result=result-"surface-flag"
        return result
    }
    fun requested(reusable:Set<String>,hasMenuOwner:Boolean,hasHostOwner:Boolean=true):Set<String> =
        (roles-reusable).let { if(hasMenuOwner)it else it-setOf("menu-layout","menu-entry") }
            .let { if(hasHostOwner)it else it-setOf("model-binding","render-attach","renderer-modes","surface-flag","radio-mode") }
}
