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
            val installed=registrar.exact(Dialog::class.java.getDeclaredMethod("show"),"xh_video_longpress_dialog","xh_video_longpress_dialog") { chain ->
                    val result = chain.proceed()
                    try {
                        val dialog = chain.thisObject as? Dialog
                        if (dialog != null) requestMineScan()
                        if (dialog != null && settingsEntry.isInLongPressMenuWindow()) {
                            settingsEntry.observeNativeMenuWindow(dialog.window?.decorView)
                            settingsEntry.scheduleLongPressMenuInjection(
                                dialog.window?.decorView,
                                { dialog.dismiss() },
                            )
                        }
                    } catch (e: Throwable) { LogUtil.warn("长按菜单 Dialog 观察失败: " + e.message) }
                    result
                }
            if(installed)count++
            LogUtil.info("  ✓ video long-press Dialog observer")
        } catch (e: Throwable) {
            LogUtil.warn("video long-press Dialog hook unavailable: " + e.message)
        }
        try {
            val popup = Class.forName("android.widget.PopupWindow", false, classLoader)
            for (methodName in listOf("showAtLocation", "showAsDropDown")) {
                val registered=registrar.methods(popup, methodName, "xh_video_longpress_popup_" + methodName) { chain ->
                    val candidate=chain.thisObject as? android.widget.PopupWindow
                    val anchor=chain.args.firstOrNull() as? android.view.View
                    val block=FeatureFaultGuard.prepare("player-guide-popup") {
                        candidate!=null && !settingsEntry.isInLongPressMenuWindow() &&
                            PlayerGuideCleaner.blockPopup(candidate,anchor,methodName=="showAsDropDown")
                    }==true
                    if(block)return@methods null
                    val result = chain.proceed()
                    try {
                        val instance = chain.thisObject as? android.widget.PopupWindow
                        if (instance != null) requestMineScan()
                        if (instance != null && settingsEntry.isInLongPressMenuWindow()) {
                            settingsEntry.observeNativeMenuWindow(instance.contentView)
                            settingsEntry.scheduleLongPressMenuInjection(
                                instance.contentView,
                                { instance.dismiss() },
                            )
                        }
                    } catch (e: Throwable) { LogUtil.warn("长按菜单 Popup 观察失败: " + e.message) }
                    result
                }
                if(registered>0)count++
            }
            LogUtil.info("  ✓ video long-press PopupWindow observers")
        } catch (e: Throwable) {
            LogUtil.warn("video long-press PopupWindow hooks unavailable: " + e.message)
        }

        return count
    }
}
