package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Durable, bounded per-route evidence independent of periodic DIAG snapshots.
 * No payload, creative ID, URL, account or video identity is logged. */
internal object AdRuntimeEvidence {
    private val counts = ConcurrentHashMap<String, AtomicInteger>()
    fun record(id: String) {
        LogUtil.incr(id)
        FeatureTrace.route(id,Stage.OBSERVED,"existing runtime counter")
        val n = counts.computeIfAbsent(id) { AtomicInteger() }.incrementAndGet()
        if (n == 1 || (n and (n - 1)) == 0)
            LogUtil.info("广告运行证据: route=$id count=$n")
    }
}
