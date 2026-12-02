package com.yagay.xhongguo

import org.junit.Assert.*
import org.junit.Test

class CompatibleApkPolicyTest {
    @Test fun onlyCurrentDomesticAdaptationHasADownloadTag() {
        assertEquals("hongguo-compatible-7.4.7.67",CompatibleApkPolicy.tag("7.4.7.67"))
        assertNull(CompatibleApkPolicy.tag("7.4.2.32"))
        assertNull(CompatibleApkPolicy.tag("../other"))
        assertEquals(VerifiedVersionDisplay.versions,VerifiedVersionDisplay.versions.filter { CompatibleApkPolicy.tag(it)!=null })
    }
    @Test fun manifestRequiresExactVersionPackageAndDigests() {
        val entry=CompatibleApkPolicy.Entry("7.4.7.67","com.phoenix.read",74767,CompatibleApkPolicy.REFERENCE_SIZE,CompatibleApkPolicy.REFERENCE_SHA256,CompatibleApkPolicy.REFERENCE_SIGNER_SHA256)
        assertTrue(entry.valid)
        assertFalse(entry.copy(version="7.4.8.32").valid)
        assertFalse(entry.copy(packageName="com.phoenix.read.oversea.gp").valid)
        assertFalse(entry.copy(sha256="unknown").valid)
        assertFalse(entry.copy(sha256="a".repeat(64)).valid)
        assertFalse(entry.copy(versionCode=74768).valid)
        assertFalse(entry.copy(signerSha256="").valid)
        assertFalse(entry.copy(signerSha256="b".repeat(64)).valid)
        assertFalse(entry.copy(size=CompatibleApkPolicy.REFERENCE_SIZE-1).valid)
        assertFalse(entry.copy(size=CompatibleApkPolicy.MAX_BYTES+1).valid)
    }
}
