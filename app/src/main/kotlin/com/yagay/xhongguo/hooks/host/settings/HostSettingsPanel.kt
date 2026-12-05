package com.yagay.xhongguo.hooks

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import com.yagay.xhongguo.ModuleSettingsStore
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.ui.SettingsSurface

/** Both native-host and fallback presentations use the exact same settings surface. */
internal object HostSettingsPanel {
    fun showing()=NativeSettingsMenuHost.showing() || activeSettingsPanel?.get()?.isShowing==true
    private var activeSettingsPanel: java.lang.ref.WeakReference<Dialog>? = null
    fun show(act:Activity,prefs:SharedPreferences,statusNote:()->String,onSaved:()->Unit) {
        if (act.isDestroyed || act.isFinishing || showing()) return
        val request=NativeSettingsMenuHost.request()
        fun surface(close:()->Unit,afterSaved:()->Unit):SettingsSurface =
            SettingsSurface(act,prefs,{ values ->
                val context=act.applicationContext
                val ok=ModuleSettingsStore.pushBatch(context,values)
                (ok && ModuleSettingsStore.pullIntoTarget(context,prefs)).also { saved ->
                    if(saved)act.runOnUiThread { afterSaved();onSaved() }
                }
            },close,false,{
                val opened=runCatching {
                    act.startActivity(Intent().setClassName(com.yagay.xhongguo.ModuleIdentity.PACKAGE,"com.yagay.xhongguo.MainActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if(opened)close()
                else Toast.makeText(act,"请打开 Xhongguo 模块 App",Toast.LENGTH_SHORT).show()
            },statusNote=statusNote)
        if(request!=null) {
            val mounted=runCatching {
                NativeSettingsMenuHost.mount(act,request) { close->surface(close,{}) }
            }.onFailure { LogUtil.error("官方菜单设置容器挂载失败",it) }.getOrDefault(false)
            if(mounted)return
            request.dismissOnce()
            LogUtil.info("设置面板: native container unverified; using translucent fallback")
        }
        try {
            val dialog=com.yagay.xhongguo.ui.InAppSettingsPanel(act,prefs)
            dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
            val surface=surface({dialog.dismiss()},{dialog.reloadPreferences()})
            activeSettingsPanel=java.lang.ref.WeakReference(dialog)
            dialog.attach(surface.view)
            surface.restorePanelPosition()
            dialog.setOnDismissListener { surface.savePanelPosition();if(activeSettingsPanel?.get()===dialog)activeSettingsPanel=null }
            dialog.setOnKeyListener { _,key,event->
                if(key==android.view.KeyEvent.KEYCODE_BACK && event.action==android.view.KeyEvent.ACTION_UP) {
                    if(!surface.back())dialog.dismiss()
                    true
                } else false
            }
            dialog.show()
            LogUtil.info("设置面板: preconfigured translucent fallback")
        } catch(e:Throwable) { LogUtil.error("模块设置面板",e) }
    }
}
