package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import java.util.concurrent.atomic.AtomicLong

/** Single serial platform publisher. Only immutable data and platform objects
 * cross this boundary. Retire runs after any in-flight old publication. */
internal class MediaPublicationController<C:Any> {
    private val lifetime=AtomicLong()
    private val queue=LatestMediaPublication()
    private val worker by lazy {
        val thread=HandlerThread("xh-media-publisher",Process.THREAD_PRIORITY_BACKGROUND)
        thread.start()
        Handler(thread.looper)
    }
    private val recent=RecentPublication<C>(1200L)
    fun life()=lifetime.get()
    fun current(life:Long)=lifetime.get()==life
    fun offer(slot:LatestMediaPublication.Slot,work:()->Unit)=queue.offer(worker,slot,work)
    fun matches(content:C,at:Long)=recent.matches(content,at)
    fun published(content:C,at:Long)=recent.published(content,at)
    fun retire(cleanup:(()->Unit)?) {
        lifetime.incrementAndGet()
        if(cleanup==null)return
        queue.clear(worker)
        worker.post { recent.clear();cleanup() }
    }
}
