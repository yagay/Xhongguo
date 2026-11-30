package com.yagay.xhongguo.hooks

import android.view.View
import com.yagay.xhongguo.LogUtil

/** Version-specific resource contracts; no View is retained. */
internal class LegacyResourceContract(private val names:()->TargetNames.Names,private val pkg:()->String) {
    fun resetResourceIds() {
        hideIds.clear()
        progressIds.clear()
        pauseIds.clear()
    }
    fun seedResourceIds() {
        if (names().useLegacySeedIds) seedIds.forEach { hideIds.add(it) }
        names().staticHideIds.forEach { hideIds.add(it) }
        names().staticProgressIds.forEach { progressIds.add(it) }
        names().pauseRestoreIds.forEach { pauseIds.add(it) }
        LogUtil.info("资源兼容：hideIds=${hideIds.joinToString { "0x%08X".format(it) }} | progressIds=${progressIds.joinToString { "0x%08X".format(it) }} | pauseIds=${pauseIds.joinToString { "0x%08X".format(it) }}")

    }

    val hideIds = mutableSetOf<Int>()
    val progressIds = mutableSetOf<Int>()
    val pauseIds = mutableSetOf<Int>()
    val hideClasses: List<String> get() = listOf(names().hideView1, names().hideView2).filter { it.isNotBlank() }

    private val seedIds = intArrayOf(
        0x7F0B03E3, 0x7F0B071E, 0x7F0B0412,
        0x7F0B0BCB, 0x7F0A00D2, 0x7F0B0C6A,
    )


    private fun resolveEntryId(
        entry: String,
        root: View?,
        targetSet: MutableSet<Int> = hideIds,
        logPrefix: String = "资源",
    ) {
        if (root == null) return
        try {
            val id=ResourceNameIndex.id(root.resources,pkg(),entry)
            if (id > 0 && targetSet.add(id)) LogUtil.info("$logPrefix $entry ID: $id")
        } catch (_: Exception) {}
    }
    private fun resolvePauseRestoreIds(root: View?) {
        if (root == null) return
        when (names().profileId) {
            "OVERSEA-7.3.1.32" -> {
                resolveEntryId("right_interact_container", root, pauseIds, "暂停恢复资源")
                resolveEntryId("ly_tools_bar_icon", root, pauseIds, "暂停恢复资源")
            }
            "CN-7.3.3.18" -> resolveEntryId("fxu", root, pauseIds, "暂停恢复资源")
        }
    }
    fun resolve(root:View?) {
        names().hideIdNames.forEach { resolveEntryId(it,root) }
        names().progressIdNames.forEach { resolveEntryId(it,root,progressIds,"进度条资源") }
        resolvePauseRestoreIds(root)
    }
}
