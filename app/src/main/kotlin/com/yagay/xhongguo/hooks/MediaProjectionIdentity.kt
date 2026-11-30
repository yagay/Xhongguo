package com.yagay.xhongguo.hooks

/** Projection changes on decoder replacement, known VID change, or a new
 * confirmed generation. Unknown legacy VID must not erase known metadata. */
internal object MediaProjectionIdentity {
    fun changed(replaced:Boolean,previousVideo:String?,nextVideo:String?,previousGeneration:Long,nextGeneration:Long):Boolean =
        replaced || (previousVideo!=null && nextVideo!=null && previousVideo!=nextVideo) ||
            (previousGeneration>=0 && nextGeneration>=0 && previousGeneration!=nextGeneration)
}
