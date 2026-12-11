package com.yagay.xhongguo.hooks

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.VideoFillPolicy
import com.yagay.xhongguo.VideoFillPolicy.LandscapeSupport
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Modifier

/** Read-only evidence from the official fullscreen entrance binding.
 * 7.4.7.67 classes18.dex u35.c.b(SaasVideoData) invokes its private
 * setFullScreenButtonVisible(Z)V first with the business capability decision;
 * a second call can hide the entrance for temporary player state (S7).
 * Observe only the first native boolean inside that exact bind. Never read
 * View.visibility, labels, dimensions or the module's hidden-control state.
 * Unmatched native ports fall back only to definite model exclusions.
 */
internal object NativeLandscapeCapability {
    private const val ROUTE="portrait-landscape-capability"
    private const val DATA="com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
    private data class ModelFields(val type:Class<*>,val vid:Field,val vertical:Field,
        val material:Field,val detailVertical:Field)
    @Volatile private var fields:ModelFields?=null
    private data class Binding(val widget:View,val owner:Activity?,val videoId:String,
        val model:Any,var allowed:Boolean?=null)
    private val pending=ThreadLocal<Binding>()
    private data class Evidence(val owner:WeakReference<Activity>,val model:WeakReference<Any>,
        val allowed:Boolean,val time:Long)
    private val records=LinkedHashMap<String,Evidence>(32,.75f,true)
    private const val MAX_RECORDS=96
    private const val TTL=120000L
    private var lastDecision:String?=null

    private fun mainThread()=Looper.myLooper()==Looper.getMainLooper()
    private fun activity(context:Context):Activity? {
        var c:Context?=context
        repeat(12) {
            if(c is Activity)return c as Activity
            c=(c as? ContextWrapper)?.baseContext ?: return null
        }
        return null
    }
    private fun field(type:Class<*>,name:String,result:Class<*>):Field=
        type.getField(name).apply { require(this.type==result && !Modifier.isStatic(modifiers)) }
    private fun concrete(method:java.lang.reflect.Method)=!Modifier.isStatic(method.modifiers) &&
        !Modifier.isAbstract(method.modifiers) && !method.isBridge && !method.isSynthetic

    fun install(loader:ClassLoader,registrar:NativeHookRegistrar) {
        try {
            val model=Class.forName(DATA,false,loader)
            val f=ModelFields(model,field(model,"vid",String::class.java),
                field(model,"vertical",java.lang.Boolean.TYPE),
                field(model,"isRelatedMaterialId",java.lang.Boolean.TYPE),
                field(model,"isVideoDetailModelVertical",java.lang.Boolean::class.java))
            fields=f
            // Reference owner is an optional observation port; structural
            // validation rejects mismatched APKs instead of hooking arbitrary
            // boolean methods. The renderer model remains independently usable.
            val type=Class.forName("u35.c",false,loader)
            require(LinearLayout::class.java.isAssignableFrom(type))
            require(type.getMethod("getEnterEpisodeButton").let { concrete(it) && TextView::class.java.isAssignableFrom(it.returnType) })
            val setter=type.getDeclaredMethod("setFullScreenButtonVisible",java.lang.Boolean.TYPE)
            require(concrete(setter) && setter.returnType==Void.TYPE && Modifier.isPrivate(setter.modifiers))
            val bind=type.declaredMethods.single { concrete(it) && it.returnType==Void.TYPE &&
                it.parameterTypes.contentEquals(arrayOf(model)) }
            val setterReady=registrar.exact(setter,ROUTE,"xh_landscape_native_decision") { chain->
                val scope=pending.get()
                if(scope!=null && scope.widget===chain.thisObject && scope.allowed==null) {
                    scope.allowed=chain.getArg(0) as? Boolean
                }
                chain.proceed()
            }
            if(!setterReady)return
            val bound=registrar.exact(bind,ROUTE,"xh_landscape_native_bind") { chain->
                val ticket=FeatureFaultGuard.prepare(ROUTE) {
                    if(!mainThread())return@prepare null
                    val view=chain.thisObject as? View ?:return@prepare null
                    val value=chain.getArg(0)?.takeIf(model::isInstance) ?:return@prepare null
                    val id=(f.vid.get(value) as? String)?.takeIf { it.isNotBlank() } ?:return@prepare null
                    Binding(view,activity(view.context),id,value)
                }
                val prior=pending.get()
                if(ticket==null)pending.remove() else pending.set(ticket)
                try {
                    val result=chain.proceed()
                    if(ticket!=null)FeatureFaultGuard.run(ROUTE) { publish(ticket) }
                    result
                } finally { if(prior==null)pending.remove() else pending.set(prior) }
            }
            if(bound)FeatureTrace.route(ROUTE,FeatureTrace.Stage.REGISTERED,"native fullscreen business binding")
        } catch(e:Exception) {
            FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"native fullscreen bind "+e.javaClass.simpleName+"; model fallback")
        } catch(e:LinkageError) {
            FeatureTrace.route(ROUTE,FeatureTrace.Stage.MISSING,"native fullscreen bind "+e.javaClass.simpleName+"; model fallback")
        }
    }
    private fun publish(ticket:Binding) {
        val owner=ticket.owner ?: return
        val allowed=ticket.allowed ?: return
        if(owner.isDestroyed || owner.isFinishing)return
        val old=records[ticket.videoId]
        records[ticket.videoId]=Evidence(WeakReference(owner),WeakReference(ticket.model),allowed,SystemClock.uptimeMillis())
        while(records.size>MAX_RECORDS)records.remove(records.keys.first())
        if(old==null || old.owner.get()!==owner || old.allowed!=allowed || old.model.get()!==ticket.model) {
            val engine=NativePlaybackSession.currentFor(owner)
            if(engine!=null && NativePlaybackSession.identity(engine)?.videoId==ticket.videoId)
                VideoFillController.refreshLater()
        }
    }
    private fun modelFor(engine:Any,vid:String,f:ModelFields):Any? {
        val wrapper=NativeHostContractResolver.observedWrapper(engine) ?: return null
        val loader=wrapper.javaClass.classLoader ?: return null
        val binding=NativeModelBinding.current(loader)
        val modelField=binding?.takeIf { it.engine.get(wrapper)===engine && it.model.type==f.type }?.model
            ?: ContractResolver.typedField(wrapper.javaClass,f.type) ?: return null
        val model=modelField.get(wrapper)?.takeIf(f.type::isInstance) ?: return null
        return model.takeIf { f.vid.get(it)==vid }
    }
    fun forCurrent(owner:Activity):LandscapeSupport {
        if(!mainThread())return LandscapeSupport.UNKNOWN
        return FeatureFaultGuard.prepare(ROUTE) {
            val engine=NativePlaybackSession.currentFor(owner) ?:return@prepare LandscapeSupport.UNKNOWN
            val identity=NativePlaybackSession.identity(engine) ?:return@prepare LandscapeSupport.UNKNOWN
            val vid=identity.videoId?.takeIf { it.isNotBlank() } ?:return@prepare LandscapeSupport.UNKNOWN
            val f=fields
            val model=f?.let { runCatching { modelFor(engine,vid,it) }.getOrNull() }
            val record=records[vid]?.takeIf {
                it.owner.get()===owner && it.model.get()!=null &&
                    (if(model!=null)it.model.get()===model else SystemClock.uptimeMillis()-it.time in 0L..TTL)
            }
            val support=when {
                record!=null -> if(record.allowed)LandscapeSupport.SUPPORTED else LandscapeSupport.UNSUPPORTED
                model!=null && f!=null -> VideoFillPolicy.modelSupport(f.vertical.getBoolean(model),
                    f.material.getBoolean(model),f.detailVertical.get(model) as? Boolean)
                else -> LandscapeSupport.UNKNOWN
            }
            val source=if(record!=null)"native-bind" else if(model!=null)"native-model" else "unconfirmed"
            val signature=identity.generation.toString()+":"+source+":"+support.name
            if(lastDecision!=signature) {
                lastDecision=signature
                LogUtil.info("竖屏拉伸: landscape="+support.name+" source="+source+" generation="+identity.generation)
                FeatureTrace.featureBatched(VideoFillPolicy.PORTRAIT,FeatureTrace.Stage.OBSERVED,
                    "native landscape="+support.name+" source="+source,ROUTE)
            }
            support
        } ?: LandscapeSupport.UNKNOWN
    }
}
