package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import com.yagay.xhongguo.LogUtil

/** Never replace the native factory result with null. Preserve list and selection
 * indices, and use the existing visibility ledger for immediate restoration. */
internal object NativeBottomTabFactory {
    const val ROUTE="native-bottom-tab-factory"
    data class Match(val owner:String,val method:String,val result:String) {
        fun encode()=listOf(owner,method,result).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                return if(p.size==3 && p.all { it.isNotBlank() && it.length<=512 })Match(p[0],p[1],p[2]) else null
            }
        }
    }
    @Volatile private var discovered:Method?=null
    private var registrar:NativeHookRegistrar?=null
    private var installed=false
    private var attempts=0
    private val main by lazy { Handler(Looper.getMainLooper()) }
    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        require(match.owner.startsWith("com.dragon.read.pages.main."))
        val owner=Class.forName(match.owner,false,loader)
        val type=Class.forName("com.dragon.read.rpc.model.BottomTabBarItemType",false,loader)
        val result=Class.forName(match.result,false,loader)
        require(type.isEnum)
        val method=owner.getDeclaredMethod(match.method,ViewGroup::class.java,type)
        require(method.returnType==result && !Modifier.isAbstract(method.modifiers) && !method.isBridge && !method.isSynthetic)
        val access=ClassMemberIndex.publicMethods(result).filter { !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic && it.parameterCount==0 }
        require(access.count { it.returnType==type }==1 && access.count { it.name=="getView" && View::class.java.isAssignableFrom(it.returnType) }==1)
        require(discovered==null || discovered==method)
        discovered=method
        main.post { bind() }
        true
    }.getOrDefault(false)
    fun install(registrar:NativeHookRegistrar) { this.registrar=registrar;bind() }
    private fun bind() {
        val r=registrar ?:return
        val method=discovered ?:return
        if(installed || attempts>=4)return
        attempts++
        if(r.exact(method,ROUTE,"xh_native_bottom_tab_factory") { chain->
            val result=chain.proceed()
            FeatureFaultGuard.run(ROUTE) {
                val parent=chain.getArg(0) as? ViewGroup
                val type=chain.getArg(1) as? Enum<*>
                if(parent!=null && type!=null && result!=null)NativeBottomTabCleaner.created(parent,type,result)
            }
            result
        }) {
            installed=true;LogUtil.info("Native bottom tab factory registered: "+method.toGenericString())
        } else if(attempts<4)main.postDelayed({ bind() },1000L*attempts)
    }
}
