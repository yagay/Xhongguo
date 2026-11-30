package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.LogUtil

/** One page-scoped adapter for the audited legacy holder/fragment contracts.
 * No off-page fallback to the latest holder; do not restore a hidden preload
 * or a native controller from a different Activity. */
internal class NativePageControls(
    private val names:()->TargetNames.Names,
    private val current:()->Activity?,
    private val clean:()->Boolean,
    private val masks:LegacyVideoMaskController
) {
    // Each explicit native event or bind gets a new identity even if the
    // same holder reports the same state after it has been reused.
    class HolderState internal constructor(val value:Int)
    private val holders=WeakNativeRegistry<HolderState>()
    private val series=WeakNativeRegistry<Unit>()
    private val homes=WeakNativeRegistry<Unit>()
    private val n get()=names()
    private fun main()=Looper.myLooper()==Looper.getMainLooper()
    private fun field(value:Any,name:String)=ContractResolver.legacyReadField(value,name)
    fun register(holder:Any?,state:Int?=null):HolderState? {
        val observed=state?.let(::HolderState)
        holders.touch(holder) { observed ?: it ?: HolderState(0) }
        return observed
    }
    fun visibleForState(holder:Any,state:HolderState):Boolean =
        holders.stateOf(holder)===state && visible(holder) && holders.stateOf(holder)===state
    fun registerSeries(fragment:Any?) { series.touch(fragment) { Unit } }
    fun registerHome(fragment:Any?) { if(n.packageName==TargetNames.CN_PACKAGE)homes.touch(fragment) { Unit } }
    fun activityFromFragment(fragment:Any?):Activity?=
        fragment?.let { ContractResolver.legacyValue(it,"getActivity") as? Activity }
    private fun root(holder:Any):View?=ContractResolver.legacyValue(holder,"getRootView") as? View ?: field(holder,"itemView") as? View
    private fun belongs(view:View?,owner:Activity?):Boolean {
        if(!main() || owner==null || owner.isDestroyed || owner.isFinishing || view==null)return false
        val decor=owner.window.decorView
        var node:View?=view
        while(node!=null && node!==decor)node=node.parent as? View
        return node===decor && view.isAttachedToWindow
    }
    fun owns(holder:Any?):Boolean=holder!=null && main() && belongs(root(holder),current())
    fun ownsFragment(fragment:Any?):Boolean=main() && current()?.let {
        !it.isDestroyed && !it.isFinishing && activityFromFragment(fragment)===it
    }==true
    fun visible(holder:Any):Boolean {
        if(!main())return false
        val view=root(holder) ?: return false
        if(!belongs(view,current()) || !view.isShown || view.width<=0 || view.height<=0)return false
        val r=Rect()
        return view.getGlobalVisibleRect(r) && r.width().toLong()*r.height()*4L>=view.width.toLong()*view.height
    }
    private fun visibleHolders()=if(!main())emptyList() else holders.snapshot().asReversed().filter { visible(it.first) }
    fun paused():Boolean? {
        for((holder,state) in visibleHolders()) {
            if(state.value==1)return false
            if(state.value==2)return true
            if(ContractResolver.legacyValue(holder,"isVideoPlaying")==true)return false
        }
        return null
    }
    fun shouldClean()=main() && clean()
    fun hideMask(holder:Any) {
        if(!shouldClean() || !owns(holder))return
        runCatching {
            val view=field(holder,n.shortMaskField) as? View ?: return
            if(belongs(view,current()) && view.visibility==View.VISIBLE) {
                masks.hide(view,true);LogUtil.incr("shortMaskDirectFallback")
            }
        }.onFailure { LogUtil.warn("native holder mask: "+it.javaClass.simpleName) }
    }
    private fun restoreMask(holder:Any) {
        if(!owns(holder))return
        runCatching {
            val view=field(holder,n.shortMaskField) as? View ?: return
            if(belongs(view,current()) && masks.restoreHolder(view))LogUtil.incr("shortMaskDirectRestore")
        }
    }
    fun reconcileMasks() {
        if(!main())return
        if(shouldClean())visibleHolders().forEach { hideMask(it.first) }
        else holders.snapshot().forEach { restoreMask(it.first) }
    }
    fun hideHomeMask(fragment:Any) {
        if(!shouldClean() || !ownsFragment(fragment) || n.packageName!=TargetNames.CN_PACKAGE ||
            n.homeFragmentMaskField.isBlank())return
        runCatching {
            val view=field(fragment,n.homeFragmentMaskField) as? View ?: return
            if(belongs(view,current()) && view.visibility==View.VISIBLE) {
                masks.hide(view,false);LogUtil.incr("homeFragmentMaskHide")
            }
        }.onFailure { LogUtil.warn("native home mask: "+it.javaClass.simpleName) }
    }
    fun reconcileHomeMasks() { if(shouldClean())homes.instances().asReversed().forEach(::hideHomeMask) }
    fun restoreControls() {
        for((holder,_) in visibleHolders()) {
            if(!owns(holder))continue
            runCatching {
                val manager=field(holder,n.shortCleanManagerField)
                if(manager!=null)NativeMethodRole.concrete(manager.javaClass,"b",Void.TYPE,Boolean::class.javaPrimitiveType!!).invoke(manager,false)
            }
            if(!owns(holder))continue
            runCatching {
                if(n.shortControlsMethod.isNotBlank())
                    holder.javaClass.getMethod(n.shortControlsMethod,Boolean::class.javaPrimitiveType!!,Boolean::class.javaPrimitiveType!!).invoke(holder,false,true)
            }
            restoreMask(holder)
            if(owns(holder))root(holder)?.requestLayout()
        }
    }
    private fun refreshHolder(holder:Any,owner:Activity,configuration:Configuration) {
        if(current()!==owner || !belongs(root(holder),owner))return
        runCatching {
            if(n.shortConfigMethod.isNotBlank())holder.javaClass.getMethod(n.shortConfigMethod,Configuration::class.java).invoke(holder,configuration)
            if(current()===owner && belongs(root(holder),owner) && n.shortLayoutResetMethod.isNotBlank())
                holder.javaClass.getMethod(n.shortLayoutResetMethod).invoke(holder)
        }
        if(current()===owner && belongs(root(holder),owner))root(holder)?.requestLayout()
    }
    fun refreshLayout(owner:Activity) {
        if(!main() || current()!==owner || owner.isFinishing || owner.isDestroyed)return
        val config=owner.resources.configuration
        val visited=java.util.IdentityHashMap<Any,Boolean>()
        for(fragment in series.instances().asReversed()) {
            if(current()!==owner)return
            if(activityFromFragment(fragment)!==owner)continue
            for(name in n.seriesLayoutFields) {
                val view=field(fragment,name) as? View ?: continue
                if(belongs(view,owner))view.requestLayout()
            }
            runCatching {
                if(n.seriesPagerGetter.isBlank() || n.seriesHolderGetter.isBlank())return@runCatching
                val pager=fragment.javaClass.getMethod(n.seriesPagerGetter).invoke(fragment) ?: return@runCatching
                val holder=pager.javaClass.getMethod(n.seriesHolderGetter).invoke(pager) ?: return@runCatching
                if(belongs(root(holder),owner)) {
                    register(holder);visited[holder]=true;refreshHolder(holder,owner,config)
                }
            }
        }
        for((holder,_) in visibleHolders())if(visited.put(holder,true)==null)refreshHolder(holder,owner,config)
    }
}
