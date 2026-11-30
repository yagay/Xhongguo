package com.yagay.xhongguo.hooks

import java.lang.ref.WeakReference

/** A renderer observation belongs to the physical wrapper and decoder,
 * and to the media revision when known. Never retain a native owner. */
internal class RenderBaselineIdentity(wrapper:Any,engine:Any,private val vid:String?,private val generation:Long?) {
    private val wrapper=WeakReference(wrapper)
    private val engine=WeakReference(engine)
    fun owns(w:Any,e:Any)=wrapper.get()===w && engine.get()===e
    fun matches(w:Any,e:Any,currentVid:String?,currentGeneration:Long?)=
        owns(w,e) && vid==currentVid &&
            (generation==null || currentGeneration==null || generation==currentGeneration)

    fun matchesDeferred(w:Any,e:Any,currentVid:String?,currentGeneration:Long?)=
        owns(w,e) && vid==currentVid && generation==currentGeneration
}
