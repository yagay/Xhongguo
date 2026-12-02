package com.yagay.xhongguo

import com.yagay.xhongguo.hooks.TargetNames

/** Stable recommendation is distinct from the APK actually used for adaptation. */
internal object VerifiedVersionDisplay {
    val clients = listOf("红果短剧" to TargetNames.CN_PACKAGE)
    val versions get() = TargetNames.SUPPORTED_CN_VERSIONS
    const val title = "推荐正式版"
    val summary get() = OfficialHongguoDownloadPolicy.VERSION
    val note get() = "推荐正式版 "+summary+"；源码参考版本 "+versions.joinToString("、")+"，正式版各项功能以运行检测为准"
    fun state(version:String?):String = when(version) {
        OfficialHongguoDownloadPolicy.VERSION -> "推荐正式版 · 功能待逐项验证"
        in versions -> "源码参考版本 · 功能逐项验证"
        else -> "当前适配范围外 · 以运行检测为准"
    }
}
