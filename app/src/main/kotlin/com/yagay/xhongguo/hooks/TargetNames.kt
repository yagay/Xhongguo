package com.yagay.xhongguo.hooks

object TargetNames {

    const val CN_PACKAGE = "com.phoenix.read"
    const val OVERSEA_PACKAGE = "com.phoenix.read.oversea.gp"
    val SUPPORTED_CN_VERSIONS = listOf("7.4.7.67")
    val SUPPORTED_OVERSEA_VERSIONS = emptyList<String>()

    /** Current target identity only. Hook bindings are discovered independently. */
    data class Names(val profileId:String,val packageName:String,val versionName:String)
    private val AUTO_TEMPLATE = Names("AUTO", CN_PACKAGE, "")

    internal val CN: Names get() = AUTO_TEMPLATE
    internal val OVERSEA: Names get() = AUTO_TEMPLATE.copy(
        packageName = OVERSEA_PACKAGE,
    )

    fun isUniversal(names: Names): Boolean = names.profileId == "AUTO" || names.profileId.startsWith("AUTO-")

    fun namesFor(pkg: String, versionName: String?, classLoader: ClassLoader? = null): Names {
        val normalized = versionName?.trim()?.substringBefore(' ').orEmpty()
        val region = if (pkg == OVERSEA_PACKAGE) "OVERSEA" else "CN"
        return AUTO_TEMPLATE.copy(
            profileId = "AUTO-$region-" + normalized.ifBlank { "unidentified" },
            packageName = pkg,
            versionName = normalized,
        )
    }

    fun isSupported(pkg: String, versionName: String?): Boolean {
        val v = versionName?.trim()?.substringBefore(' ') ?: return false
        return when (pkg) {
            CN_PACKAGE -> v in SUPPORTED_CN_VERSIONS
            OVERSEA_PACKAGE -> v in SUPPORTED_OVERSEA_VERSIONS
            else -> false
        }
    }
}
