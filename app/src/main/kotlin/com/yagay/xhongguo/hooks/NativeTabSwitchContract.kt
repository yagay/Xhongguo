package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Looper
import android.view.View
import com.yagay.xhongguo.FeatureTrace
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Observe an accepted native tab selection before the Fragment transaction commits. */
internal object NativeTabSwitchContract {
    const val ROUTE="native-tab-switch"
    const val OWNER="com.dragon.read.pages.main.MainFragmentActivity"
    const val TAB="com.dragon.read.rpc.model.BottomTabBarItemType"
    data class Match(val callback:String,val selected:String,val lookup:String,val button:String) {
        fun encode()=listOf(callback,selected,lookup,button).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size!=4 || p.any { it.isBlank() || it.length>512 })return null
                return Match(p[0],p[1],p[2],p[3])
            }
        }
    }
    private data class Binding(val callback:Method,val selected:Field,val lookup:Method,val buttonView:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching {
            fun load(name:String)=Class.forName(name,false,loader)
            val owner=load(OWNER)
            val tab=load(TAB)
            val button=load(match.button)
            require(Activity::class.java.isAssignableFrom(owner) && tab.isEnum)
            val selected=owner.getDeclaredField(match.selected).apply {
                require(type==tab && !Modifier.isStatic(modifiers) && !isSynthetic)
                isAccessible=true
            }
            Binding(NativeMethodRole.concrete(owner,match.callback,Void.TYPE,tab,tab,String::class.java),selected,
                NativeMethodRole.concrete(owner,match.lookup,button,tab),
                NativeMethodRole.interfaceDispatch(button,"getView",View::class.java))
        }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,binding)
    }
    fun install(loader:ClassLoader,registrar:NativeHookRegistrar,enabled:()->Boolean,beforeSwitch:(Activity,View)->Boolean) {
        val b=NativeContractRegistry.get(loader,key) ?: return
        val observed=FeatureTrace.counter(ROUTE,FeatureTrace.Stage.OBSERVED,"selected tab and native button agree")
        val blocked=FeatureTrace.counter(ROUTE,FeatureTrace.Stage.BLOCKED,"active navigation button could not be verified")
        registrar.exact(b.callback,ROUTE,"xh_native_tab_switch") { chain->
            if(Looper.myLooper()==Looper.getMainLooper())FeatureFaultGuard.run(ROUTE) {
                if(!enabled())return@run
                val activity=chain.thisObject as? Activity ?: return@run
                val previous=chain.getArg(0)
                val next=chain.getArg(1)
                if(previous===next || next==null || activity.isFinishing || activity.isDestroyed ||
                    b.selected.get(activity)!==next)return@run
                val button=b.lookup.invoke(activity,next)
                val view=button?.let { b.buttonView.invoke(it) as? View }
                if(view!=null && beforeSwitch(activity,view))observed.incrementAndGet()
                else blocked.incrementAndGet()
            }
            chain.proceed()
        }
    }
}
