package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.ViewGroup
import java.lang.reflect.Field

/** Prove the main Activity owns both typed bottom views in its current decor.
 * Cache the fields, not the Views: the host can replace either during rebind. */
internal object NativeBottomLayoutEvidence {
    private const val FRAME = "com.dragon.read.widget.BottomTabFrameLayout"
    private const val BAR = "com.dragon.read.widget.BottomTabBarLayout"
    private data class Fields(val frame: Field, val bar: Field)
    private data class Lookup(val fields: Fields?)
    private val cache = WeakIdentityStore<Class<*>,Lookup>()

    fun matches(owner: Activity?): Boolean {
        if(owner==null || Looper.myLooper()!=Looper.getMainLooper() ||
            owner.isDestroyed || owner.isFinishing || owner.isInPictureInPictureMode ||
            owner.isInMultiWindowMode || !NativeMetadataAccess.extendsType(owner.javaClass,NativeBusinessResolver.MAIN))return false
        val decor=owner.window.peekDecorView()?.rootView ?:return false
        if(!decor.isAttachedToWindow)return false
        val fields=cache.getOrPut(owner.javaClass) {
            Lookup(runCatching {
                fun member(name:String):Field {
                    val type=Class.forName(name,false,owner.classLoader)
                    require(ViewGroup::class.java.isAssignableFrom(type))
                    return requireNotNull(ContractResolver.typedField(owner.javaClass,type))
                }
                Fields(member(FRAME),member(BAR))
            }.getOrNull())
        }.fields ?:return false
        return runCatching {
            val frame=fields.frame.get(owner) as? ViewGroup ?:return@runCatching false
            val bar=fields.bar.get(owner) as? ViewGroup ?:return@runCatching false
            frame!==bar && frame.isAttachedToWindow && bar.isAttachedToWindow &&
                frame.parent!=null && bar.parent!=null && frame.rootView===decor && bar.rootView===decor
        }.getOrDefault(false)
    }
}
