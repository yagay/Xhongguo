package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil

/** Shared native view-rule execution for setter hooks, settled full scans,
 * and dirty-root scans. Classification and reversible claims are identical
 * regardless of the observation entry. Native detectors remain injected. */
internal class PlayerUiRuleEngine(
    private val bottom:LegacyBottomNavigationCleaner,
    private val masks:LegacyVideoMaskController,
    private val refreshCleaner:RefreshControlCleaner,
    private val seriesToolbar:SeriesToolbarController,
    private val legacyViews:LegacyVisibilityOwners,
    private val quickMatch:(View?)->Boolean,
    private val shouldCollapseControl:(View?)->Boolean,
    private val isProgressBar:(View?)->Boolean,
    private val requestFullScan:()->Unit
) {
    private fun setModuleVisibility(v:View,visibility:Int,role:LegacyVisibilityRole) =
        legacyViews.hide(v,role,visibility)
    private enum class QuickRule { NATIVE_NAV, NATIVE_MASK, BACKDROP, CONTROL }
    private fun quickRule(v:View):QuickRule?=when {
        bottom.isNativeMainBottomFrame(v)->QuickRule.NATIVE_NAV
        bottom.isNativeVideoFeedBottomMask(v)->QuickRule.NATIVE_MASK
        bottom.isHomeBottomBackdropMarker(v)->QuickRule.BACKDROP
        bottom.isKnownBottomBackdrop(v) || bottom.isKnownMainBottomNav(v) || bottom.isMainBottomNavContainer(v) || quickMatch(v)->QuickRule.CONTROL
        else->null
    }
    private data class ControlEffect(val role:LegacyVisibilityRole,val visibility:Int)
    private fun controlEffect(v:View)=ControlEffect(
        if(bottom.isKnownMainBottomNav(v) || bottom.isKnownBottomBackdrop(v) || bottom.isMainBottomNavContainer(v))
            LegacyVisibilityRole.NAVIGATION else LegacyVisibilityRole.CONTROLS,
        if(shouldCollapseControl(v))View.GONE else View.INVISIBLE)
    private fun applyQuickRule(v:View,rule:QuickRule?):Boolean {
        when(rule) {
            QuickRule.NATIVE_NAV->bottom.collapseNativeMainBottomFrame(v)
            QuickRule.NATIVE_MASK->bottom.collapseNativeVideoFeedBottomMask(v)
            QuickRule.BACKDROP->bottom.collapseHomeBottomBackdrop(v)
            QuickRule.CONTROL->{
                if(v.visibility==View.VISIBLE || ViewMutationRegistry.desired(v)==View.VISIBLE) {
                    val before=v.visibility
                    val effect=controlEffect(v)
                    setModuleVisibility(v,effect.visibility,effect.role)
                    if(before!=v.visibility) {
                        if(effect.visibility==View.GONE) {
                            ViewLayoutMutation.ensureLayout(v,true);LogUtil.incr("collapseControl")
                        }
                        LogUtil.incr("blindOK")
                    }
                }
            }
            null->return false
        }
        return true
    }
    private data class RuleMatch(val quick:QuickRule?,val maskKnown:Boolean,val refresh:Boolean,
        val toolbar:Int,val progress:Boolean)
    private fun matchRules(view:View,mask:Int):RuleMatch {
        val quick=mask and LegacyUiRules.QUICK!=0
        return RuleMatch(if(quick)quickRule(view) else null,quick && masks.known(view),
            mask and LegacyUiRules.REFRESH!=0 && refreshCleaner.matches(view),
            if(mask and LegacyUiRules.TOOLBAR!=0)seriesToolbar.kind(view) else 0,
            mask and LegacyUiRules.PROGRESS!=0 && isProgressBar(view))
    }
    /** Before-proceed path shares classification with settled scans, but only
     * claims constraints: it never recursively invokes the native setter. */
    fun claim(view:View,mask:Int):Int? {
        val match=matchRules(view,mask)
        var effective:Int?=null
        fun claim(role:LegacyVisibilityRole,visibility:Int) {
            effective=legacyViews.claim(view,role,visibility,View.VISIBLE) ?: effective
        }
        if(mask and LegacyUiRules.QUICK!=0) {
            if(match.maskKnown)claim(LegacyVisibilityRole.MASK,View.INVISIBLE)
            when(match.quick) {
                QuickRule.NATIVE_NAV->{
                    bottom.rememberNavigation(view)
                    claim(LegacyVisibilityRole.NAVIGATION,View.GONE)
                }
                QuickRule.NATIVE_MASK->{
                    bottom.rememberBackdrop(view)
                    requestFullScan()
                    claim(LegacyVisibilityRole.NAVIGATION,View.GONE)
                }
                QuickRule.BACKDROP->{
                    requestFullScan()
                    claim(LegacyVisibilityRole.NAVIGATION,View.GONE)
                }
                QuickRule.CONTROL->controlEffect(view).let { claim(it.role,it.visibility) }
                null->Unit
            }
        }
        if(match.refresh) {
            refreshCleaner.remember(view)
            claim(LegacyVisibilityRole.REFRESH,View.GONE)
        }
        if(match.toolbar!=0) {
            seriesToolbar.remember(view,match.toolbar)
            claim(LegacyVisibilityRole.TOOLBAR,View.INVISIBLE)
        }
        if(match.progress)
            claim(LegacyVisibilityRole.PROGRESS,View.GONE)
        return effective
    }
    fun apply(node:View,active:Int,stillCurrent:()->Boolean={true}):Int {
            var matched=0
            // Unlike a hide rule, guard registration must descend even if a
            // parent matched a separate cleanup rule.
            if(active and LegacyUiRules.TOOLBAR_GUARD!=0)seriesToolbar.installGuard(node)
            if(!stillCurrent())return matched
            val match=matchRules(node,active)
            if(!stillCurrent())return matched
            if(applyQuickRule(node,match.quick))matched=matched or LegacyUiRules.QUICK
            if(!stillCurrent())return matched
            if(match.toolbar!=0 && seriesToolbar.hideMatched(node,match.toolbar)) {
                matched=matched or LegacyUiRules.TOOLBAR
            }
            if(!stillCurrent())return matched
            if(match.progress) {
                if(node.visibility==View.VISIBLE || ViewMutationRegistry.desired(node)==View.VISIBLE) {
                    setModuleVisibility(node,View.GONE,LegacyVisibilityRole.PROGRESS);LogUtil.incr("progressHide")
                }
                matched=matched or LegacyUiRules.PROGRESS
            }
            if(match.refresh && stillCurrent()) {
                refreshCleaner.hide(node);matched=matched or LegacyUiRules.REFRESH
            }
            return matched
    }

    fun scan(root:View?,mask:Int,limit:Int=Int.MAX_VALUE,stillCurrent:()->Boolean={true}):Boolean {
        if(root==null || mask==0)return true
        val apply:(View,Int)->Int={ node,active->apply(node,active,stillCurrent) }
        val index=UiTraversalEngine.current()
        return if(index!=null)LegacyUiRules.walkChildren(root,mask,index::direct,limit,stillCurrent,apply)
            else LegacyUiRules.walkIndexed(root,mask,{ node->(node as? ViewGroup)?.childCount ?: 0 },
                { node,i->(node as? ViewGroup)?.getChildAt(i) },limit,stillCurrent,apply)
    }

}
