package com.yagay.xhongguo.hooks

import android.app.Activity
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.yagay.xhongguo.LogUtil

/** Temporary pause presentation over the verified native control adapters. */
internal class NativePauseControls(
    private val resources:LegacyResourceContract,
    private val seriesToolbar:SeriesToolbarController,
    private val insideDecor:(View?)->Boolean,
    private val universal:()->Boolean,
) {
    private val lease=PauseControlRestoreLease()
    private val rightViewAgencies=WeakNativeRegistry<Unit>()

    fun registerRightViewAgency(agency:Any?) { rightViewAgencies.touch(agency) { Unit } }

    private fun forceOnePauseRestoreView(v:View?) { lease.reveal(v) }

    private fun scanTreePauseRestore(v: View?,stillCurrent:()->Boolean) {
        if (v == null || !stillCurrent()) return
        try {
            if (v.id > 0 && resources.pauseIds.contains(v.id)) {
                forceOnePauseRestoreView(v)
            }
        } catch (_: Throwable) {}
        if (v is ViewGroup) for (i in 0 until v.childCount) {
            if(!stillCurrent())return
            scanTreePauseRestore(v.getChildAt(i),stillCurrent)
        }
    }

    private fun forcePauseEpisodeSelector(root: View?,stillCurrent:()->Boolean) {
        if (root == null || !stillCurrent()) return
        if (root is TextView) {
            val text = try { SeriesEpisodeLabel.nativeText(root).trim() } catch (_: Throwable) { "" }
            val hit = text.contains("选集") || text.equals("Episodes", true) || text.startsWith("Episode", true)
            if (hit && stillCurrent()) {
                forceOnePauseRestoreView(root)

                var node: View? = root.parent as? View
                var depth = 0
                var candidate: View? = null
                while (node != null && depth++ < 4) {
                    if (node is ViewGroup && node.width > 0 && node.height > 0) {
                        val density = try { node.resources.displayMetrics.density.coerceAtLeast(0.1f) } catch (_: Throwable) { 1f }
                        val h = node.height / density
                        if (h in 30f..64f) { candidate = node; break }
                    }
                    node = node.parent as? View
                }
                if (candidate != null && stillCurrent()) {
                    forceOnePauseRestoreView(candidate)
                    if(stillCurrent())seriesToolbar.remember(candidate, 2)
                }
            }
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) {
            if(!stillCurrent())return
            forcePauseEpisodeSelector(root.getChildAt(i),stillCurrent)
        }
    }

    private fun forcePauseRightTree(rightRoot:View,owner:Activity,stillCurrent:()->Boolean) {
        if(!stillCurrent() || !insideDecor(rightRoot))return
        forceOnePauseRestoreView(rightRoot)
        scanTreePauseRestore(rightRoot,stillCurrent)

        val decor = try { owner.window.decorView } catch (_: Throwable) { null }
        var node = rightRoot.parent as? View
        var depth = 0
        while (node != null && depth++ < 3) {
            if (node === decor || !stillCurrent()) break
            val suppressed = try {
                node.visibility != View.VISIBLE ||
                    node.alpha < 0.99f ||
                    java.lang.Math.abs(node.translationX) > 1f ||
                    java.lang.Math.abs(node.translationY) > 1f
            } catch (_: Throwable) { false }
            if (suppressed) forceOnePauseRestoreView(node)
            node = node.parent as? View
        }
    }

    private fun activeManagedRightRoot(owner:Activity):View? {
        val decor=owner.window.decorView
        val window=Rect()
        if(!decor.getGlobalVisibleRect(window))return null
        return NativeRightControls.managedRoots().filter { root->
            if(!root.isAttachedToWindow || root.rootView!==decor || !insideDecor(root) ||
                root.width<=0 || root.height<=0)return@filter false
            val bounds=Rect()
            if(!root.getGlobalVisibleRect(bounds) || !bounds.intersect(window))return@filter false
            bounds.width().toLong()*bounds.height()*2L>=root.width.toLong()*root.height
        }.singleOrNull()
    }

    fun reveal(owner:Activity,player:Boolean,controls:Boolean,stillCurrent:()->Boolean) {
        if (player) {
            for (entry in seriesToolbar.snapshot()) {
                if(!stillCurrent())return
                val toolbar=entry.first
                if (insideDecor(toolbar)) forceOnePauseRestoreView(toolbar)
            }
            if(universal()) {
                val selector=PlayerControlCleaner.pauseEpisodeSelector(owner)
                if(stillCurrent() && insideDecor(selector))forceOnePauseRestoreView(selector)
            } else forcePauseEpisodeSelector(owner.window.decorView,stillCurrent)
        }

        if (controls) {
            if(stillCurrent())activeManagedRightRoot(owner)?.let { forcePauseRightTree(it,owner,stillCurrent) }
            for (root in NativeWindowRoots.collect(owner)) {
                if(!stillCurrent())return
                scanTreePauseRestore(root,stillCurrent)
            }

            for (agency in rightViewAgencies.instances()) {
                try {
                    if(!stillCurrent())return
                    val rightRoot=ContractResolver.legacyReadField(agency,"p") as? View ?: continue
                    forcePauseRightTree(rightRoot,owner,stillCurrent)
                } catch (_: Throwable) {}
            }
        }
    }

    fun restore() {
        val count=lease.restore()
        if(count>0)LogUtil.info("pause restore temporary states restored: $count")
    }

}
