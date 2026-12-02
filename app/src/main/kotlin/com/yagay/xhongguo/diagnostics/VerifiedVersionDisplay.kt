package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.TargetNames

/** The current validation target and the scope of evidence shown in the UI. */
internal object VerifiedVersionDisplay {
    val clients = listOf("红果短剧" to TargetNames.CN_PACKAGE)
    val versions = listOf("7.4.7.67")
    const val title = "当前适配版本"
    val summary get() = versions.joinToString("、")
    const val note = "仅列出当前适配的国版，各项功能以实际运行检测为准"
    fun state(version: String?): String =
        if (version in versions) "当前适配版本 · 功能逐项验证" else "当前适配范围外 · 以运行检测为准"
}
