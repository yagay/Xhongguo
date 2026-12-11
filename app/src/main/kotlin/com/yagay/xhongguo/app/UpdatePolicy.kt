package com.yagay.xhongguo

/** Pure, shared manifest validation. URLs are derived locally, never trusted from JSON. */
internal object UpdatePolicy {
    const val REPO = "https://github.com/yagay/Xhongguo-release"
    const val APK = ModuleIdentity.UPDATE_APK
    const val PACKAGE = ModuleIdentity.PACKAGE
    const val MANIFEST = "$REPO/releases/latest/download/" + ModuleIdentity.UPDATE_MANIFEST
    const val MAX_SIZE = 67108864L
    private val version = Regex("1\\.1\\.0-release\\.([1-9][0-9]{0,7})")
    private val digest = Regex("[a-f0-9]{64}")
    data class Entry(val name:String,val code:Long,val tag:String,val size:Long,val sha256:String,val signerSha256:String,
                     val packageName:String,val channel:String,val notes:String="") {
        val valid:Boolean get() {
            val sequence=version.matchEntire(name)?.groupValues?.get(1)?.toLongOrNull() ?: return false
            return packageName==PACKAGE && channel=="release" && tag=="v$name" && code==100000000L+sequence &&
                size in 1..MAX_SIZE && digest.matches(sha256) && digest.matches(signerSha256)
        }
        val url:String get()="$REPO/releases/download/$tag/$APK"
        fun newer(installed:Long)=valid && code>installed
    }
    /** Automatic prompts acknowledge a version once; manual checks bypass this policy. */
    fun shouldPrompt(entry:Entry,installed:Long,dismissedCode:Long,mute:Boolean):Boolean =
        !mute && entry.newer(installed) && entry.code>dismissedCode
    fun allowedHost(host:String)=host=="github.com" || host=="release-assets.githubusercontent.com" ||
        host=="objects.githubusercontent.com" || host=="github-releases.githubusercontent.com"
}
