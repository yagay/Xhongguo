package com.yagay.xhongguo.hooks
import org.junit.Assert.*
import org.junit.Test
import android.app.ActivityManager

class LifecycleEvidenceTest {
    @Test fun explicitTaskVisibilityOverridesProcessImportance() {
        assertTrue(LifecycleEvidence.taskHidden(false,ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND,true))
        assertFalse(LifecycleEvidence.taskHidden(true,ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED,false))
        assertFalse(LifecycleEvidence.taskHidden(null,-1,false))
        assertTrue(LifecycleEvidence.taskHidden(null,ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED,false))
    }
}
