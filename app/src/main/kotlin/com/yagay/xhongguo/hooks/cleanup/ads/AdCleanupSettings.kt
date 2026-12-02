package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.AdCleanupPolicy
import com.yagay.xhongguo.LogUtil

/** Atomic preference snapshot shared by all advertising routes in the target process. */
internal object AdCleanupSettings {
    @Volatile private var selected = emptySet<AdCleanupPolicy.Category>()
    fun configure(categories: Set<AdCleanupPolicy.Category>) {
        val snapshot = categories.toSet()
        if (selected != snapshot) {
            selected = snapshot
            LogUtil.info("广告清理分类: " + snapshot.joinToString(",") { it.name })
        }
    }
    fun enabled(masterOn: Boolean, adsOn: Boolean, category: AdCleanupPolicy.Category): Boolean =
        AdCleanupPolicy.enabled(masterOn, adsOn, selected, category)
}
