package com.yagay.xhongguo

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.UserManager

/** Runs only in the module APK process, not injected host processes. */
class ModuleApplication:Application() {
    override fun onCreate() {
        super.onCreate()
        if(packageName!=ModuleIdentity.PACKAGE)return
        ModuleRemoteConfig.start(this)
        if(getSystemService(UserManager::class.java)?.isUserUnlocked==false) {
            val receiver=object:BroadcastReceiver() {
                override fun onReceive(context:Context,intent:Intent) {
                    if(intent.action!=Intent.ACTION_USER_UNLOCKED)return
                    runCatching { unregisterReceiver(this) }
                    ModuleRemoteConfig.refresh(applicationContext)
                }
            }
            runCatching {
                val filter=IntentFilter(Intent.ACTION_USER_UNLOCKED)
                if(Build.VERSION.SDK_INT>=33)registerReceiver(receiver,filter,Context.RECEIVER_NOT_EXPORTED)
                else @Suppress("DEPRECATION") registerReceiver(receiver,filter)
            }
        }
    }
}
