package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.LogUtil

/** The same SettingsSurface as the standalone module. Host window lifetime
 * and post-save reconciliation belong here, not in hook registration. */
internal object HostSettingsPanel {
    private fun dp(ctx:Context,value:Float)=(ctx.resources.displayMetrics.density*value+0.5f).toInt()
    fun showing()=activeSettingsPanel?.get()?.isShowing==true
    private var activeSettingsPanel: java.lang.ref.WeakReference<Dialog>? = null
    fun show(act:Activity,prefs:SharedPreferences,statusNote:()->String,onSaved:()->Unit) {
        if (act.isDestroyed || act.isFinishing || activeSettingsPanel?.get()?.isShowing == true) return
        try {
            val dialog = com.yagay.xhongguo.ui.InAppSettingsPanel(act,prefs)
            dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            val surface = com.yagay.xhongguo.ui.SettingsSurface(act, prefs, { values ->
                val context=act.applicationContext
                val ok=ModuleSettingsStore.pushBatch(context,values)
                (ok && ModuleSettingsStore.pullIntoTarget(context,prefs)).also { saved ->
                    if(saved)act.runOnUiThread { dialog.reloadPreferences();onSaved() }
                }
            }, { dialog.dismiss() }, false, {
                val opened = runCatching {
                    act.startActivity(Intent().setClassName(com.yagay.xhongguo.ModuleIdentity.PACKAGE, "com.yagay.xhongguo.MainActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (opened) dialog.dismiss()
                else Toast.makeText(act, "请打开 Xhongguo 模块 App", Toast.LENGTH_SHORT).show()
            }, statusNote = statusNote)
            activeSettingsPanel = java.lang.ref.WeakReference(dialog)
            dialog.attach(surface.view)
            surface.restorePanelPosition()
            dialog.setOnDismissListener { surface.savePanelPosition();if(activeSettingsPanel?.get()===dialog)activeSettingsPanel=null }
            dialog.setOnKeyListener { _, key, event ->
                if (key == android.view.KeyEvent.KEYCODE_BACK && event.action == android.view.KeyEvent.ACTION_UP) {
                    if (!surface.back()) dialog.dismiss()
                    true
                } else false
            }
            dialog.show()
        } catch (e: Throwable) { LogUtil.error("模块设置面板", e) }
    }
}
