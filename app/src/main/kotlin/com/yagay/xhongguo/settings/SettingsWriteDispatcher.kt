package com.yagay.xhongguo

import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** Serial durable transactions. Acknowledgements always return to main;
 * the caller refreshes from persisted preferences, never speculative state. */
internal object SettingsWriteDispatcher {
    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor { work ->
        Thread(work,"xh-settings-writer").apply { isDaemon=true }
    }
    fun submit(write:()->Boolean,done:(Boolean)->Unit) {
        worker.execute {
            val result=runCatching(write).getOrDefault(false)
            main.post { done(result) }
        }
    }
}
