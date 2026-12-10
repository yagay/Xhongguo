package com.yagay.xhongguo.hooks

import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import java.lang.reflect.Method

/** Routes a disabled manual refresh through the native gesture admission check. */
internal object NativeFeedRefresh {
    const val LAYOUT="com.dragon.read.component.shortvideo.impl.feedtab.PullToRefreshDetectLayout"
    const val ROUTE="native-feed-manual-refresh"
    data class Match(val gate:String) {
        fun encode()=gate
        companion object {
            fun decode(value:String)=value.takeIf { it.isNotBlank() && it.length<=512 && '|' !in it }?.let(::Match)
        }
    }
    private val key=NativeContractRegistry.Key(ROUTE,Method::class.java)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val gate=runCatching {
            val layout=Class.forName(LAYOUT,false,loader)
            require(FrameLayout::class.java.isAssignableFrom(layout))
            val bool=java.lang.Boolean.TYPE
            NativeMethodRole.concrete(layout,"onInterceptTouchEvent",bool,MotionEvent::class.java)
            NativeMethodRole.concrete(layout,"onTouchEvent",bool,MotionEvent::class.java)
            NativeMethodRole.concrete(layout,match.gate,bool)
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,gate)
    }
    fun install(module:MainHook,loader:ClassLoader,audit:HookBindingAudit,enabled:()->Boolean):Boolean {
        val gate=NativeContractRegistry.get(loader,key) ?: return false
        return NativeHookRegistrar(module,audit).exact(gate,ROUTE,"xh_native_feed_manual_refresh") { chain->
            val original=chain.proceed()
            val view=chain.thisObject as? View
            if(original!=true || view?.isAttachedToWindow!=true || !enabled())return@exact original
            val activity=MessagePageBoundary.activity(view.context) ?:return@exact original
            if(MessagePageBoundary.protected(activity) || NativeBusinessResolver.knownPage(activity.javaClass)!=NativeBusinessResolver.Page.FEED)return@exact original
            FeatureTrace.featureBatched("pull_refresh",FeatureTrace.Stage.APPLIED,"native manual refresh declined",ROUTE)
            false
        }
    }
}
