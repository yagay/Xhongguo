package com.yagay.xhongguo.hooks

import android.app.Activity
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Suppress the native Mine presentation aggregate only; never edit unread state. */
internal object NativeMineBadgeAction {
    const val ROUTE="native-mine-badge-action"
    private const val OWNER="com.dragon.read.pages.main.MainFragmentActivity"
    private const val KEY="player_control_home_red_dot"
    data class Match(val owner:String,val method:String,val model:String) {
        fun encode()=listOf(owner,method,model).joinToString("|")
        companion object {
            fun decode(raw:String):Match? {
                val parts=raw.split('|')
                return if(parts.size==3 && parts.all { it.isNotBlank() && it.length<=512 })Match(parts[0],parts[1],parts[2]) else null
            }
        }
    }
    @Volatile private var discovered:Method?=null
    private var registrar:NativeHookRegistrar?=null
    private var enabled:()->Boolean={false}
    private var installed:Method?=null
    private var bindingAttempts=0
    private val main by lazy { Handler(Looper.getMainLooper()) }
    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        require(match.owner==OWNER)
        val owner=Class.forName(match.owner,false,loader)
        val model=Class.forName(match.model,false,loader)
        val shape=ClassMemberIndex.fields(model).filterNot { Modifier.isStatic(it.modifiers) || it.isSynthetic }
            .groupingBy { it.type.name }.eachCount()
        require(shape["com.dragon.read.component.biz.api.model.RedDotType"]==1 &&
            shape["java.lang.String"]==2 && shape["int"]==1 && shape["android.os.Bundle"]==1)
        val method=ContractResolver.verifiedDeclared(owner,match.method,Void.TYPE,arrayOf(model),false) ?:return@runCatching false
        require(Activity::class.java.isAssignableFrom(owner) && !model.isPrimitive &&
            method.returnType==Void.TYPE && !Modifier.isStatic(method.modifiers) &&
            !Modifier.isAbstract(method.modifiers) && !method.isBridge && !method.isSynthetic)
        val previous=discovered
        require(previous==null || previous==method)
        discovered=method
        main.post { bind() }
        true
    }.getOrDefault(false)
    fun install(registrar:NativeHookRegistrar,enabled:()->Boolean) {
        this.registrar=registrar
        this.enabled=enabled
        bind()
    }
    private fun bind() {
        val r=registrar ?:return
        val method=discovered ?:return
        if(installed==method || bindingAttempts>=4)return
        bindingAttempts++
        if(r.exact(method,ROUTE,"xh_mine_badge_native_presentation") { chain->
            val suppress=FeatureFaultGuard.prepare(ROUTE) {
                val owner=chain.thisObject as? Activity
                owner!=null && !owner.isDestroyed && !owner.isFinishing &&
                    !MessagePageBoundary.protected(owner) && enabled() && chain.getArg(0)!=null
            }==true
            if(!suppress)chain.proceed()
            else {
                val result=chain.proceed(arrayOf<Any?>(null))
                FeatureTrace.featureBatched(KEY,FeatureTrace.Stage.TRIGGERED,"native Mine badge presentation cleared",ROUTE)
                result
            }
        }) {
            installed=method
            LogUtil.info("我的导航角标原生展示合同: "+method.toGenericString())
        } else if(bindingAttempts<4) {
            main.postDelayed({ bind() },1000L*bindingAttempts)
        }
    }
}
