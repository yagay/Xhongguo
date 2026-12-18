package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method

/** No player is cached across a swipe. Resolve the same native wrapper that
 * owns the selected landscape surface, including when the SDK VID is late. */
internal object LandscapePlaybackTarget {
    data class Target(val wrapper:Any,val engine:Any,val view:View,val business:String?,
        val sdk:String?,val state:Int,val action:Method) {
        fun same(other:Target?)=other!=null && wrapper===other.wrapper && engine===other.engine &&
            view===other.view && business==other.business && sdk==other.sdk
    }
    private data class Access(val fragment:java.lang.reflect.Field,val adapter:java.lang.reflect.Field)
    private val key=NativeContractRegistry.Key("landscape-active-adapter",Access::class.java)
    private fun active(a:Activity,loader:ClassLoader,b:NativeAdapterContract.Binding):Any? {
        val access=NativeContractRegistry.get(loader,key) ?: run {
            val fragment=Class.forName("com.dragon.read.component.shortvideo.impl.fullscreen.ShortSeriesLandFragment",false,loader)
            val owner=ContractResolver.typedField(a.javaClass,fragment) ?:return null
            val adapter=ContractResolver.typedField(fragment,b.adapter) ?:return null
            NativeContractRegistry.put(loader,key,Access(owner,adapter))
        }
        val fragment=access.fragment.get(a) ?:return null
        if(NativeMetadataAccess.call(fragment,"getActivity")!==a)return null
        val adapter=access.adapter.get(fragment) ?:return null
        val handler=b.getHandler.invoke(adapter) ?:return null
        return b.activeWrapper.get(handler)
    }

    fun read(a:Activity,report:Boolean=false):Target? {
        if(Looper.myLooper()!=Looper.getMainLooper() || !LandscapePlaybackControls.isLandscape(a) ||
            a.isDestroyed || a.isFinishing || !a.hasWindowFocus() || a.isInPictureInPictureMode ||
            MessagePageBoundary.protected(a))return null
        val root=a.window.peekDecorView() ?:return null
        val loader=a.javaClass.classLoader ?:return null
        val contract=NativeHostContractResolver.resolve(loader) ?:return null
        val selection=NativeCommentSelection.current(a)
        val adapter=NativeAdapterContract.resolve(loader)
        val active=adapter?.let { runCatching { active(a,loader,it) }.getOrNull() }
        val candidates=NativeHostContractResolver.gestureWrappers(root).toMutableList()
        if(active!=null && candidates.none { it===active })candidates.add(active)
        val targets=candidates.mapNotNull { wrapper->runCatching {
            val engine=NativeHostContractResolver.existingEngine(wrapper) ?:return@runCatching null
            val view=NativeHostContractResolver.gestureRenderer(a,wrapper,engine) ?:return@runCatching null
            val state=NativePlaybackSession.state(engine) ?:return@runCatching null
            val vidField=NativeCommentSelection.installedContract()?.vid
            val business=vidField?.let { field->
                val model=ContractResolver.typedField(wrapper.javaClass,field.declaringClass)?.get(wrapper)
                model?.let { field.get(it) as? String }?.takeIf { it.isNotBlank() }
            }
            if(!LandscapeTargetPolicy.accepts(state,active==null || active===wrapper,selection?.vid,business))
                return@runCatching null
            val method=ContractResolver.method(wrapper.javaClass,if(state==1)"pause" else "resume","void")
                ?:return@runCatching null
            if(java.lang.reflect.Modifier.isStatic(method.modifiers) || !contract.wrapperInterface.isInstance(wrapper))
                return@runCatching null
            Target(wrapper,engine,view,business,NativePlaybackSession.videoId(engine),state,method)
        }.getOrNull() }
        if(report)LogUtil.info("横屏双击 原生目标 candidates=${candidates.size} matched=${targets.size} adapter=${active!=null} selected=${selection!=null}")
        return targets.singleOrNull()
    }
}

internal object LandscapeTargetPolicy {
    fun accepts(state:Int,active:Boolean,selected:String?,business:String?)=
        active && (state==1 || state==2) && (selected==null || selected==business)
}
