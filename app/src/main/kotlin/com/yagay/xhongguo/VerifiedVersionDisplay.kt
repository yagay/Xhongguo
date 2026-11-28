package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.NativeHookContract
import com.yagay.xhongguo.hooks.TargetNames

/** Presentation only. An APK signature audit is not a guarantee of every feature. */
internal object VerifiedVersionDisplay {
    val clients = listOf("红果短剧" to TargetNames.CN_PACKAGE)
    val versions = listOf(NativeHookContract.APK_VERSION)
    const val title = "已验证的版本"
    val summary get() = versions.joinToString("、")
    const val note = "已核对国版 APK 接口；各项功能以实际运行检测为准"
    fun state(version: String?): String =
        if (version in versions) "已核对 APK 接口 · 功能逐项验证" else "未列入已验证版本 · 以运行检测为准"
}
