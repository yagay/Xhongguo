package com.yagay.xhongguo.hooks

import android.app.Activity
import android.graphics.Rect
import android.view.View
import com.yagay.xhongguo.LogUtil

/** Temporary pause presentation over the verified native control adapters. */
internal class NativePauseControls(
    private val seriesToolbar:SeriesToolbarController,
    private val insideDecor:(View?)->Boolean,
) {
    private val lease=PauseControlRestoreLease()
    private fun forceOnePauseRestoreView(v:View?) { lease.reveal(v) }

    private fun forcePauseRightTree(rightRoot:View,owner:Activity,stillCurrent:()->Boolean) {
        if(!stillCurrent() || !insideDecor(rightRoot))return
        forceOnePauseRestoreView(rightRoot)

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
            if(!root.getGlobalVisibleRect(bounds)) {
                // Paused native controls may be invisible but still attached
                // to the same decor. Use their actual laid-out bounds only.
                if(root.visibility==View.VISIBLE)return@filter false
                val position=IntArray(2)
                root.getLocationOnScreen(position)
                val decorPosition=IntArray(2)
                decor.getLocationOnScreen(decorPosition)
                val x=position[0]-decorPosition[0];val y=position[1]-decorPosition[1]
                bounds.set(x,y,x+root.width,y+root.height)
            }
            if(!bounds.intersect(window))return@filter false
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
            val selector=PlayerControlCleaner.pauseEpisodeSelector(owner)
            if(stillCurrent() && insideDecor(selector))forceOnePauseRestoreView(selector)
        }

        if (controls) {
            if(stillCurrent())activeManagedRightRoot(owner)?.let { forcePauseRightTree(it,owner,stillCurrent) }
        }
    }

    fun restore() {
        val count=lease.restore()
        if(count>0)LogUtil.info("pause restore temporary states restored: $count")
    }

}
