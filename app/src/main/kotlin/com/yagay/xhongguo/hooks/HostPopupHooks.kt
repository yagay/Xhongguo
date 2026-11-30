package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.LogUtil
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.Hooker
import android.app.Dialog

/** Native popup observation, preserving the original menu and hook IDs. */
internal object HostPopupHooks {
    fun install(module:MainHook,classLoader:ClassLoader,registrar:NativeHookRegistrar,
                settingsEntry:HostSettingsEntryController,requestMineScan:()->Unit):Int {
        var count=0
        // Hook native popup presentation rather than replacing the video's
        // long-press listener. The original menu and gesture always proceed.
        try {
            module.hook(Dialog::class.java.getDeclaredMethod("show"))
                .setId("xh_video_longpress_dialog")
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(Hooker { chain ->
                    val result = chain.proceed()
                    try {
                        val dialog = chain.thisObject as? Dialog
                        if (dialog != null) requestMineScan()
                        if (dialog != null && settingsEntry.isInLongPressMenuWindow()) {
                            settingsEntry.scheduleLongPressMenuInjection(
                                dialog.window?.decorView,
                                { dialog.dismiss() },
                            )
                        }
                    } catch (e: Throwable) { LogUtil.warn("长按菜单 Dialog 观察失败: " + e.message) }
                    result
                })
            count++
            LogUtil.info("  ✓ video long-press Dialog observer")
        } catch (e: Throwable) {
            LogUtil.warn("video long-press Dialog hook unavailable: " + e.message)
        }
        try {
            val popup = Class.forName("android.widget.PopupWindow", false, classLoader)
            for (methodName in listOf("showAtLocation", "showAsDropDown")) {
                registrar.methods(popup, methodName, "xh_video_longpress_popup_" + methodName) { chain ->
                    val result = chain.proceed()
                    try {
                        val instance = chain.thisObject as? android.widget.PopupWindow
                        if (instance != null) requestMineScan()
                        if (instance != null && settingsEntry.isInLongPressMenuWindow()) {
                            settingsEntry.scheduleLongPressMenuInjection(
                                instance.contentView,
                                { instance.dismiss() },
                            )
                        }
                    } catch (e: Throwable) { LogUtil.warn("长按菜单 Popup 观察失败: " + e.message) }
                    result
                }
            }
            count++
            LogUtil.info("  ✓ video long-press PopupWindow observers")
        } catch (e: Throwable) {
            LogUtil.warn("video long-press PopupWindow hooks unavailable: " + e.message)
        }

        return count
    }
}
