package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import java.lang.ref.WeakReference
import com.yagay.xhongguo.LogUtil

/** Old toolbar object evidence and reversible UI presentation. This adapter
 * never becomes an independent playback state authority on universal profiles. */
internal class LegacyNativeToolbarController(private val main:Handler,
    private val names:()->TargetNames.Names,private val current:()->Activity?,
    private val restoring:()->Boolean) {
    private val layers=WeakNativeRegistry<Unit>()
    private val bases=WeakNativeRegistry<Unit>()
    private val visibility=EpochTaskGroup(main)
    fun register(layer:Any?) {
        if(layer==null)return
        val added=layers.touch(layer) { Unit }
        if(added)LogUtil.info("video layer registered: "+layer.javaClass.name)
        if(added && restoring()) {
            val owner=WeakReference(current())
            val ref=WeakReference(layer)
            val generation=NativePlaybackSession.generation()
            main.post {
                if(owner.get()===current() && generation==NativePlaybackSession.generation() && restoring())
                    ref.get()?.let { setOne(it,true) }
            }
        }
    }
    fun registerBase(layer:Any?) { bases.touch(layer) { Unit } }
    private fun setOne(layer:Any,visible:Boolean) {
        val name=when(layer.javaClass.name) {
            "com.dragon.read.pages.video.layers.toolbarlayer.ToolbarLayerFixed"->names().fixedToolbarShowMethod
            "com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer"->names().customizeToolbarShowMethod
            else->return
        }
        runCatching { ContractResolver.legacyDeclared(layer.javaClass,name,Boolean::class.javaPrimitiveType!!)?.invoke(layer,visible) }
            .onFailure { LogUtil.warn("set video toolbar visible="+visible+" failed: "+layer.javaClass.name) }
    }
    fun setVisible(visible:Boolean) {
        visibility.cancel()
        val owner=WeakReference(current())
        val generation=NativePlaybackSession.generation()
        visibility.postDelayed({
            if(owner.get()!==current() || generation!=NativePlaybackSession.generation() || (visible && !restoring()))return@postDelayed
            for(layer in layers.instances()) {
                setOne(layer,visible)
                if(visible && layer.javaClass.name=="com.dragon.read.pages.video.customizelayers.CustomizeToolbarLayer")
                    runCatching {
                        val bool=Boolean::class.javaPrimitiveType!!
                        ContractResolver.legacyDeclared(layer.javaClass,names().customizeToolbarApplyMethod,bool,bool,bool)
                            ?.invoke(layer,true,false,false)
                    }
            }
            for(layer in bases.instances())runCatching {
                ContractResolver.legacyDeclared(layer.javaClass,"a",Boolean::class.javaPrimitiveType!!)?.invoke(layer,visible)
            }
        },0L)
    }
    fun detectPaused():Boolean? {
        for(layer in layers.instances().asReversed()) {
            val inquirer=ContractResolver.legacyValue(layer,"getVideoStateInquirer") ?: continue
            if(ContractResolver.legacyValue(inquirer,"isPaused")==true)return true
            if(ContractResolver.legacyValue(inquirer,"isPlaying")==true)return false
        }
        return null
    }
}
