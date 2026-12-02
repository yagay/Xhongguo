package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
import com.yagay.xhongguo.LogUtil

/** Shared native view-rule execution for setter hooks, settled full scans,
 * and dirty-root scans. Classification and reversible claims are identical
 * regardless of the observation entry. Native detectors remain injected. */
internal class PlayerUiRuleEngine(
    private val bottom:LegacyBottomNavigationCleaner,
    private val refreshCleaner:RefreshControlCleaner,
    private val seriesToolbar:SeriesToolbarController,
    private val legacyViews:LegacyVisibilityOwners,
    private val recognition:NativeControlRecognition,
    private val requestFullScan:()->Unit
) {
    private fun setModuleVisibility(v:View,visibility:Int,role:LegacyVisibilityRole) =
        legacyViews.hide(v,role,visibility)
    private fun applyQuickRule(v:View,rule:NativeControlRecognition.QuickMatch?):Boolean {
        when(rule?.kind) {
            NativeControlRecognition.QuickKind.NATIVE_NAV->bottom.collapseNativeMainBottomFrame(v)
            NativeControlRecognition.QuickKind.NATIVE_MASK->bottom.collapseNativeVideoFeedBottomMask(v)
            NativeControlRecognition.QuickKind.BACKDROP->bottom.collapseHomeBottomBackdrop(v)
            NativeControlRecognition.QuickKind.CONTROL->{
                if(v.visibility==View.VISIBLE || ViewMutationRegistry.desired(v)==View.VISIBLE) {
                    val before=v.visibility
                    val effect=rule ?: return false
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
    private data class RuleMatch(val quick:NativeControlRecognition.QuickMatch?,val refresh:Boolean,
        val toolbar:Int,val progress:Boolean)
    private fun matchRules(view:View,mask:Int):RuleMatch {
        val quick=mask and LegacyUiRules.QUICK!=0
        return RuleMatch(if(quick)recognition.quick(view) else null,
            mask and LegacyUiRules.REFRESH!=0 && refreshCleaner.matches(view),
            if(mask and LegacyUiRules.TOOLBAR!=0)seriesToolbar.kind(view) else 0,
            mask and LegacyUiRules.PROGRESS!=0 && recognition.isProgressBar(view))
    }
    /** Before-proceed path shares classification with settled scans, but only
     * claims constraints: it never recursively invokes the native setter. */
    fun claim(view:View,mask:Int,stillCurrent:()->Boolean={true}):Int? {
        if(!stillCurrent())return null
        val match=matchRules(view,mask)
        if(!stillCurrent())return null
        var effective:Int?=null
        fun claim(role:LegacyVisibilityRole,visibility:Int) {
            if(stillCurrent())effective=legacyViews.claim(view,role,visibility,View.VISIBLE) ?: effective
        }
        if(mask and LegacyUiRules.QUICK!=0) {
            when(match.quick?.kind) {
                NativeControlRecognition.QuickKind.NATIVE_NAV->{
                    bottom.rememberNavigation(view)
                    claim(LegacyVisibilityRole.NAVIGATION,View.GONE)
                }
                NativeControlRecognition.QuickKind.NATIVE_MASK->{
                    bottom.rememberBackdrop(view)
                    requestFullScan()
                    claim(LegacyVisibilityRole.NAVIGATION,View.GONE)
                }
                NativeControlRecognition.QuickKind.BACKDROP->{
                    requestFullScan()
                    claim(LegacyVisibilityRole.NAVIGATION,View.GONE)
                }
                NativeControlRecognition.QuickKind.CONTROL->match.quick?.let { claim(it.role,it.visibility) }
                null->Unit
            }
        }
        if(match.refresh && stillCurrent()) {
            refreshCleaner.remember(view)
            claim(LegacyVisibilityRole.REFRESH,View.GONE)
        }
        if(match.toolbar!=0 && stillCurrent()) {
            seriesToolbar.remember(view,match.toolbar)
            claim(LegacyVisibilityRole.TOOLBAR,View.INVISIBLE)
        }
        if(match.progress)
            claim(LegacyVisibilityRole.PROGRESS,View.GONE)
        // If a newer owner appeared during recognition, keep the existing
        // registry's constraint rather than publishing a stale decision.
        return if(stillCurrent())effective else ViewMutationRegistry.hostVisibility(view,View.VISIBLE)
    }
    fun apply(node:View,active:Int,stillCurrent:()->Boolean={true}):Int {
            var matched=0
            // Unlike a hide rule, guard registration must descend even if a
            // parent matched a separate cleanup rule.
            if(active and LegacyUiRules.TOOLBAR_GUARD!=0)seriesToolbar.installGuard(node)
            if(!stillCurrent())return matched
            val match=matchRules(node,active)
            if(!stillCurrent())return matched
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
