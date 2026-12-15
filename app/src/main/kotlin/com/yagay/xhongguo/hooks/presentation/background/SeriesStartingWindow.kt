package com.yagay.xhongguo.hooks

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.yagay.xhongguo.MainHook
import io.github.libxposed.api.XposedInterface.Hooker

/** Only suppress the preview for a fresh, explicit, same-package auto transition. */
internal object SeriesStartingWindow {
    fun install(module: MainHook, loader: ClassLoader) {
        runCatching {
            val record = Class.forName("com.android.server.wm.ActivityRecord", false, loader)
            val intentField = record.getDeclaredField("intent").apply { isAccessible = true }
            val caller = record.getDeclaredField("launchedFromPackage").apply { isAccessible = true }
            val methods = record.declaredMethods.filter {
                it.name == "showStartingWindow" && it.returnType == Void.TYPE &&
                    it.parameterTypes.firstOrNull() == record
            }
            check(methods.isNotEmpty())
            for (method in methods) {
                NativeHookRegistrar.installSystemPreview(module, method, Hooker { chain ->
                    val owner = chain.thisObject
                    val skip = runCatching {
                        caller.get(owner) == TargetNames.CN_PACKAGE &&
                            matches(intentField.get(owner) as? Intent)
                    }.getOrDefault(false)
                    if (skip) {
                        Log.i("Xhongguo", "Skipped background series starting window")
                        null
                    } else chain.proceed()
                })
            }
            Log.i("Xhongguo", "Series preview hooks=" + methods.size)
        }.onFailure { Log.w("Xhongguo", "Series preview unavailable", it) }
    }

    private fun matches(intent: Intent?): Boolean {
        val component = intent?.component ?: return false
        if (component.packageName != TargetNames.CN_PACKAGE ||
            component.className != BackgroundSeriesTransitionGuard.SERIES ||
            intent.action == Intent.ACTION_VIEW || intent.hasCategory(Intent.CATEGORY_BROWSABLE) ||
            intent.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0 ||
            intent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION == 0) return false
        // Never unmarshal application extras in system_server.
        val prefix = BackgroundSeriesTransitionGuard.PREVIEW_MARK
        val tag = intent.categories?.firstOrNull { it.startsWith(prefix) } ?: return false
        val at = tag.substring(prefix.length).toLongOrNull() ?: return false
        return SystemClock.uptimeMillis() - at in 0L..2000L
    }
}
