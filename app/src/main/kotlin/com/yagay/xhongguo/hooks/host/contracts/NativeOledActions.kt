package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MainHook
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Filter the verified brightness command from the client's native appearance-action list. */
internal object NativeOledActions {
    const val ROUTE="native-oled-actions"
    data class Match(val action:String,val nameField:String,val valueField:String,val owner:String,val method:String) {
        fun encode()=listOf(action,nameField,valueField,owner,method).joinToString("|")
        companion object {
            fun decode(raw:String):Match? {
                val parts=raw.split('|')
                if(parts.size!=5 || parts.any { it.isBlank() || it.length>512 })return null
                return Match(parts[0],parts[1],parts[2],parts[3],parts[4])
            }
        }
    }
    private data class Binding(val action:Class<*>,val method:Method)
    private val key=NativeContractRegistry.Key(ROUTE,Binding::class.java)
    private fun resolve(loader:ClassLoader,match:Match):Binding {
        val action=Class.forName(match.action,false,loader)
        val dispatcher=Class.forName(match.owner,false,loader)
        val integer=Integer.TYPE
        action.getDeclaredConstructor(String::class.java,integer)
        val name=action.getDeclaredField(match.nameField)
        val value=action.getDeclaredField(match.valueField)
        require(name.type==String::class.java && value.type==integer &&
            !Modifier.isStatic(name.modifiers) && !Modifier.isStatic(value.modifiers))
        return Binding(action,NativeMethodRole.concrete(dispatcher,match.method,Void.TYPE,List::class.java))
    }
    fun accept(loader:ClassLoader,match:Match):Boolean {
        val binding=runCatching { resolve(loader,match) }.getOrNull() ?: return false
        return NativeContractRegistry.accept(loader,key,binding)
    }
    fun withoutBrightness(original:List<*>,action:Class<*>):ArrayList<Any?>? {
        val remaining=original.filterNot(action::isInstance)
        return if(remaining.size==original.size)null else ArrayList(remaining)
    }
    fun install(module:MainHook,loader:ClassLoader,version:String?,versionCode:Long,
                audit:HookBindingAudit,enabled:()->Boolean):Boolean {
        val binding=NativeContractRegistry.get(loader,key) ?: run {
            if(version!="7.4.7.67" || versionCode!=74767L)return false
            resolve(loader,Match("qg3.a","a","b","og3.h","a"))
        }
        return NativeHookRegistrar(module,audit).exact(binding.method,"oledBrightBlock","xh_current_oled_actions") { chain->
            val replacement=if(enabled()) FeatureFaultGuard.prepare("oled-action-filter") {
                val original=chain.getArg(0) as? List<*> ?: return@prepare null
                withoutBrightness(original,binding.action)
            } else null
            if(replacement==null)chain.proceed() else {
                val result=chain.proceed(arrayOf<Any?>(replacement))
                LogUtil.incr("oledBrightBlock")
                FeatureTrace.featureBatched("oled_protect",FeatureTrace.Stage.APPLIED,"brightness action excluded from native dispatch","oledBrightBlock")
                result
            }
        }
    }
}
