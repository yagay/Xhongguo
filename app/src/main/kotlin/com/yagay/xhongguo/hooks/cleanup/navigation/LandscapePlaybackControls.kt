package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Looper
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.util.WeakHashMap

/** The APK has a dedicated ShortSeriesLandActivity. Never change system
 * rotation, ordinary Activity orientation or a portrait-exit request. */
internal object LandscapePlaybackControls {
    private const val OWNER="com.dragon.read.component.shortvideo.impl.fullscreen.ShortSeriesLandActivity"
    private const val KEY="landscape_reverse_rotation"
    private val saved=WeakHashMap<Activity,Int>()
    private var writing=false
    private fun landscapeRequest(value:Int)=value in setOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE)
    fun isLandscape(a:Activity?)=a!=null && NativeMetadataAccess.extendsType(a.javaClass,OWNER) &&
        (a.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE || landscapeRequest(a.requestedOrientation))
    fun reconcile(a:Activity,enabled:Boolean) {
        if(Looper.myLooper()!=Looper.getMainLooper() || a.isFinishing || a.isDestroyed)return
        if(!NativeMetadataAccess.extendsType(a.javaClass,OWNER))return
        runCatching {
            if(!enabled || a.isInPictureInPictureMode) {
                val old=saved.remove(a) ?: return
                if(a.requestedOrientation==ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                    writing=true
                    try { a.requestedOrientation=old } finally { writing=false }
                }
            } else if(isLandscape(a)) {
                val previous=a.requestedOrientation
                if(previous!=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                    saved.putIfAbsent(a,previous)
                    writing=true
                    try { a.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE } finally { writing=false }
                }
                if(a.requestedOrientation==ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
                    FeatureTrace.featureBatched(KEY,FeatureTrace.Stage.APPLIED,"native landscape sensor orientation requested")
            }
        }.onFailure { LogUtil.warn("横屏反向旋转: "+it.javaClass.simpleName) }
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,enabled:()->Boolean) {
        runCatching {
            val owner=Class.forName(OWNER,false,loader)
            require(Activity::class.java.isAssignableFrom(owner))
            val method=Activity::class.java.getDeclaredMethod("setRequestedOrientation",Integer.TYPE)
            registrar.exact(method,"landscape-orientation","xh_landscape_sensor_orientation") { chain ->
                val a=chain.thisObject as? Activity
                val requested=chain.getArg(0) as? Int
                if(!writing && a!=null && requested!=null && Looper.myLooper()==Looper.getMainLooper() && owner.isInstance(a)) {
                    if(enabled() && !a.isInPictureInPictureMode && landscapeRequest(requested)) {
                        saved[a]=requested
                        val result=chain.proceed(arrayOf<Any?>(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE))
                        if(a.requestedOrientation==ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
                            FeatureTrace.featureBatched(KEY,FeatureTrace.Stage.APPLIED,"native landscape request converted")
                        result
                    } else {
                        saved.remove(a)
                        chain.proceed()
                    }
                } else chain.proceed()
            }
        }.onFailure { LogUtil.warn("横屏方向合同未匹配 "+it.javaClass.simpleName) }
    }
}
