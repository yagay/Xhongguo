package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class UpdatePolicyTest {
    private val e=UpdatePolicy.Entry("1.1.0-release.26",100000026,"v1.1.0-release.26",
        4000000,"a".repeat(64),"b".repeat(64),UpdatePolicy.PACKAGE,"release")
    @Test fun strictlyNewerReleaseUsesActualVersionCode() {
        assertTrue(e.valid)
        assertTrue(e.newer(20261200))
        assertTrue(e.newer(100000025))
        assertFalse(e.newer(100000026))
        assertFalse(e.newer(100000027))
    }
    @Test fun automaticPromptRespectsDismissalAndPersistentMute() {
        val newer=e.copy(name="1.1.0-release.27",code=100000027,tag="v1.1.0-release.27")
        assertTrue(UpdatePolicy.shouldPrompt(e,100000025,0,false))
        assertFalse(UpdatePolicy.shouldPrompt(e,100000025,e.code,false))
        assertTrue(UpdatePolicy.shouldPrompt(newer,100000025,e.code,false))
        assertFalse(UpdatePolicy.shouldPrompt(newer,100000025,e.code,true))
        assertFalse(UpdatePolicy.shouldPrompt(e,100000026,0,false))
        assertFalse(UpdatePolicy.shouldPrompt(e.copy(channel="test"),100000025,0,false))
    }
    @Test fun distributionNeverAcceptsOtherPackageOrAsset() {
        val original = BuildConfig.FLAVOR == "original"
        val expected = if (original) "com.yagay.xhongguo" else "io.github.yagay.xhongguo"
        val other = if (original) "io.github.yagay.xhongguo" else "com.yagay.xhongguo"
        assertEquals(expected, ModuleIdentity.PACKAGE)
        assertEquals(expected + ".settings", ModuleIdentity.SETTINGS_AUTHORITY)
        assertEquals(if (original) "xhongguo_settings" else "xhongguo_settings_lsposed", ModuleIdentity.PREF_FILE)
        assertEquals(if (original) "K_红果logs" else "K_红果logs_lsposed", ModuleIdentity.LOG_DIR)
        assertEquals(if (original) "Xhongguo-release.apk" else "Xhongguo-lsposed-release.apk", UpdatePolicy.APK)
        assertTrue(UpdatePolicy.MANIFEST.endsWith(if (original) "/latest.json" else "/latest-lsposed.json"))
        assertFalse(e.copy(packageName=other).valid)
        assertTrue(e.url.endsWith("/" + UpdatePolicy.APK))
    }
    @Test fun rejectsWrongIdentityOrInvalidManifest() {
        assertFalse(e.copy(code=26).valid)
        assertFalse(e.copy(tag="../bad").valid)
        assertFalse(e.copy(packageName="other").valid)
        assertFalse(e.copy(channel="test").valid)
        assertFalse(e.copy(signerSha256="unknown").valid)
        assertFalse(e.copy(size=UpdatePolicy.MAX_SIZE+1).valid)
        assertTrue(e.url.startsWith(UpdatePolicy.REPO+"/releases/download/"))
        assertFalse(UpdatePolicy.allowedHost("github.com.evil.example"))
        assertTrue(UpdatePolicy.allowedHost("release-assets.githubusercontent.com"))
    }
}
