package com.yagay.xhongguo

import com.yagay.common.SettingsWriter

/** Preserve original settings API and the application's own durable write implementation. */
internal object SettingsWriteDispatcher {
    fun submit(write:()->Boolean,done:(Boolean)->Unit){
        SettingsWriter.submit({write()},false){done(it)}
    }
}
