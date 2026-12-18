package com.yagay.xhongguo.hooks

import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/** Independently verified presentation ports. Never change original unread models. */
internal object NativeMineBadgePorts {
    enum class Kind(val route:String,val static:Boolean) {
        DOT("native-mine-badge-dot",false), TEXT("native-mine-badge-text",false),
        GATE("native-mine-badge-gate",true), SIDEBAR("native-mine-badge-sidebar",true)
    }
    data class Match(val kind:Kind,val owner:String,val method:String,val dotField:String?=null) {
        fun encode()=listOfNotNull(kind.name,owner,method,dotField).joinToString("|")
        companion object {
            fun decode(value:String):Match? {
                val p=value.split('|')
                if(p.size !in 3..4 || p.any { it.isBlank() || it.length>512 })return null
                val kind=runCatching { Kind.valueOf(p[0]) }.getOrNull() ?:return null
                if((kind==Kind.DOT)!=(p.size==4))return null
                return Match(kind,p[1],p[2],p.getOrNull(3))
            }
        }
    }
    private const val KEY="player_control_home_red_dot"
    private const val TAB="com.dragon.read.rpc.model.BottomTabBarItemType"
    private val methods=java.util.concurrent.ConcurrentHashMap<Kind,Method>()
    @Volatile private var dotView:java.lang.reflect.Field?=null
    fun confirmedDot(button:Any):android.view.View? {
        val field=dotView ?:return null
        if(!field.declaringClass.isInstance(button))return null
        return runCatching { field.get(button) as? android.view.View }.getOrNull()
    }
    private val installed=mutableSetOf<Kind>()
    private val attempts=mutableMapOf<Kind,Int>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var registrar:NativeHookRegistrar?=null
    private var enabled:()->Boolean={false}
    fun accept(loader:ClassLoader,match:Match):Boolean=runCatching {
        val kind=match.kind
        if(kind==Kind.GATE)require(match.owner=="com.dragon.read.kmp.mine.reddot.KmpMineRedDotManager")
        if(kind==Kind.SIDEBAR)require(match.owner=="com.dragon.read.component.biz.impl.mine.sidebar.SidebarPageDataManager")
        val owner=Class.forName(match.owner,false,loader)
        val args=when(kind) {
            Kind.DOT,Kind.GATE->arrayOf(Boolean::class.javaPrimitiveType!!)
            Kind.TEXT->arrayOf(Int::class.javaPrimitiveType!!,String::class.java)
            Kind.SIDEBAR->arrayOf(List::class.java)
        }
        val m=owner.getDeclaredMethod(match.method,*args)
        val result=when(kind) { Kind.GATE->Boolean::class.javaPrimitiveType;Kind.SIDEBAR->List::class.java;else->Void.TYPE }
        require(m.returnType==result && Modifier.isStatic(m.modifiers)==kind.static &&
            !Modifier.isAbstract(m.modifiers) && !m.isSynthetic && !m.isBridge)
        // A generic bottom badge setter may serve multiple tabs. Require a typed
        // receiver accessor, never guess which integer corresponds to MyProfile.
        if(!kind.static)require(owner.methods.any { it.parameterCount==0 && it.returnType.name==TAB && !Modifier.isStatic(it.modifiers) })
        val field=if(kind==Kind.DOT)owner.getDeclaredField(requireNotNull(match.dotField)).apply {
            require(type==android.view.View::class.java && !Modifier.isStatic(modifiers))
            isAccessible=true
        } else null
        val previous=methods.putIfAbsent(kind,m)
        require(previous==null || previous==m)
        if(field!=null)dotView=field
        main.post {
            bind(kind)
            if(field!=null)FeatureFaultGuard.run(kind.route) { NativeHomeNavigation.refreshBoundBadges(enabled()) }
        }
        true
    }.getOrDefault(false)
    fun install(registrar:NativeHookRegistrar,enabled:()->Boolean) {
        this.registrar=registrar;this.enabled=enabled
        Kind.entries.forEach(::bind)
    }
    private fun mine(receiver:Any?):Boolean {
        if(receiver==null)return false
        val accessor=ClassMemberIndex.publicMethods(receiver.javaClass).filter {
            it.parameterCount==0 && it.returnType.name==TAB && !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic
        }.singleOrNull() ?:return false
        return (accessor.invoke(receiver) as? Enum<*>)?.name=="MyProfile"
    }
    private fun sidebar(value:Any?):List<*>? {
        val list=value as? List<*> ?:return null
        var changed=false
        val result=list.map { item->
            if(item==null || item.javaClass.name!="com.dragon.read.rpc.model.MsgGroup")return@map item
            val type=item.javaClass
            val count=type.getField("unreadCount")
            val show=type.getField("showUnreadCount")
            require(count.type==Int::class.javaPrimitiveType && show.type==Boolean::class.javaPrimitiveType)
            if(count.getInt(item)==0 && !show.getBoolean(item))return@map item
            val fields=generateSequence<Class<*>>(type) { it.superclass }.flatMap { it.declaredFields.asSequence() }.filter { !Modifier.isStatic(it.modifiers) }.toList()
            require(fields.all { Modifier.isPublic(it.modifiers) && !Modifier.isFinal(it.modifiers) })
            val copy=type.getConstructor().newInstance()
            fields.forEach { it.set(copy,it.get(item)) }
            count.setInt(copy,0);show.setBoolean(copy,false);changed=true
            copy
        }
        return if(changed)result else null
    }
    private fun bind(kind:Kind) {
        val r=registrar ?:return
        val method=methods[kind] ?:return
        val n=attempts[kind] ?:0
        if(kind in installed || n>=4)return
        attempts[kind]=n+1
        if(r.exact(method,kind.route,"xh_mine_badge_"+kind.name.lowercase(java.util.Locale.ROOT)) { chain->
            // Until the message data flow is proven presentation-only, keep shared
            // static gate/model routes observational. Receiver-scoped bottom-tab
            // display routes remain active; never affect message business state.
            if(kind.static) {
                FeatureTrace.featureBatched(KEY,FeatureTrace.Stage.OBSERVED,"shared badge port pass-through "+kind.name,kind.route)
                return@exact chain.proceed()
            }
            val active=FeatureFaultGuard.prepare(kind.route) { enabled() && mine(chain.thisObject) }==true
            if(!active)chain.proceed()
            else {
                val replacement=FeatureFaultGuard.prepare(kind.route) {
                    when(kind) {
                        Kind.DOT->if(chain.getArg(0)==true)arrayOf<Any?>(false) else null
                        Kind.TEXT->if((chain.getArg(1) as? String).isNullOrEmpty())null else arrayOf<Any?>(chain.getArg(0),"")
                        Kind.SIDEBAR->sidebar(chain.getArg(0))?.let { arrayOf<Any?>(it) }
                        Kind.GATE->emptyArray<Any?>()
                    }
                }
                if(replacement==null)chain.proceed()
                else {
                    val result=if(kind==Kind.GATE)false else chain.proceed(replacement)
                    FeatureTrace.featureBatched(KEY,FeatureTrace.Stage.TRIGGERED,"native display port "+kind.name,kind.route)
                    result
                }
            }
        }) {
            installed.add(kind)
            LogUtil.info("Mine badge display port registered: "+kind.name+" "+method.toGenericString())
        } else if(n<3)main.postDelayed({ bind(kind) },1000L*(n+1))
    }
}
