package com.yagay.xhongguo.hooks

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** Verified 74232 and 74767 native external action contracts. No overlay or fake enum. */
internal class NativeVideoMenuEntry private constructor(
    private val entry: Any,
    private val itemType: Class<*>,
    private val external: Method,
    private val externalId: Method,
    private val eventType: Class<*>,
    private val eventAction: java.lang.reflect.Field,
    private val actionType: Class<*>,
    private val actionId: Method,
    private val f0: Class<*>,
    private val f1: Class<*>,
    private val unit: Any
) {
    data class Replacement(val items: List<*>, val callback: Any)
    private val invoke0 = f0.getMethod("invoke")
    private val invoke1 = f1.getMethod("invoke", Any::class.java)
    fun isOurItem(value: Any?): Boolean = value != null && itemType.isInstance(value) &&
        external.invoke(value)?.let { externalId.invoke(it) == ID } == true
    private fun isOurEvent(value: Any?): Boolean = value != null && value.javaClass == eventType &&
        eventAction.get(value)?.let { it.javaClass == actionType && actionId.invoke(it) == ID } == true
    fun append(items: List<*>, dismiss: Any?, original: Any?, enabled: () -> Boolean,
               open: () -> Unit): Replacement? = runCatching {
        require(f0.isInstance(dismiss) && f1.isInstance(original))
        val appended = items.filterNot(::isOurItem) + entry
        val callback = Proxy.newProxyInstance(f1.classLoader,arrayOf(f1)) { proxy, method, args ->
            when (method.name) {
                "invoke" -> {
                    val value = args?.getOrNull(0)
                    if (isOurEvent(value)) {
                        if (enabled()) {
                            LogUtil.incr("nativeVideoMenuSettingsClicked")
                            runCatching { invoke0.invoke(dismiss) }
                            Handler(Looper.getMainLooper()).post { open() }
                        }
                        unit
                    } else {
                        try { invoke1.invoke(original,value) }
                        catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
                    }
                }
                "equals" -> proxy === args?.getOrNull(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "XhongguoMoreMenuCallback"
                else -> null
            }
        }
        LogUtil.incr("nativeVideoMenuSettingsAppended")
        Replacement(appended,callback)
    }.onFailure { LogUtil.error("原生菜单末尾入口准备失败", unwrap(it)) }.getOrNull()

    companion object {
        private const val ID = "com.yagay.xhongguo.settings"
        // fa5.d constructor is an optimized Kotlin default-argument constructor.
        // classes5.dex: mask bit 0x02 supplies the non-null secondary string ("").
        private const val VISUAL_DEFAULT_SECONDARY_TEXT = 0x02
        private fun unwrap(error: Throwable): Throwable {
            var cause = error
            while (cause is java.lang.reflect.InvocationTargetException && cause.targetException != null)
                cause = cause.targetException
            return cause
        }
        fun bind(loader: ClassLoader, item: Class<*>, f0: Class<*>, f1: Class<*>): NativeVideoMenuEntry? {
            var stage = "resolve-contract"
            return runCatching {
            fun load(n: String) = Class.forName(n,false,loader)
            val base = "com.dragon.read.component.shortvideo.ssbiz.panel.more."
            val bool = Boolean::class.javaPrimitiveType!!
            val int = Int::class.javaPrimitiveType!!
            val slotType = load(base+"extension.MorePanelSlot")
            val toneType = load(base+"extension.MorePanelItemTone")
            val dislikeType = load(base+"state.MorePanelDislikeScene")
            val modern=item.name=="uh5.d"
            require(modern || item.name=="ha5.d")
            val extPackage=if(modern)"sh5" else "fa5"
            val modelPackage=item.name.substringBeforeLast('.')
            val imageType = load(if(modern)"androidx.compose.ui.graphics.h1" else "androidx.compose.ui.graphics.g1")
            val imageImpl = load("androidx.compose.ui.graphics.i")
            val visualType = load(extPackage+".d")
            val externalType = load(extPackage+".b")
            val action = load(extPackage+".b\$a")
            val sourceType = load(modelPackage+".f")
            val source = load(modelPackage+".f\$b")
            val event = load(modelPackage+".b\$e")
            val actionEvent = load(extPackage+".a\$a")
            val eventAction = event.getDeclaredField("a").apply {
                require(type == load(extPackage+".a")); isAccessible = true
            }
            val eventId = actionEvent.getMethod("getItemId").apply { require(returnType == String::class.java) }
            val externalMethod = item.getDeclaredMethod("b").apply { require(returnType==externalType); isAccessible=true }
            val externalId = externalType.getMethod("getId").apply { require(returnType==String::class.java) }
            require(imageType.isAssignableFrom(imageImpl) && externalType.isAssignableFrom(action) && sourceType.isAssignableFrom(source))
            stage = "bitmap"
            val bitmap = Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color=Color.WHITE; style=Paint.Style.STROKE; strokeWidth=3.5f; strokeCap=Paint.Cap.ROUND
            }
            canvas.drawCircle(24f,24f,14f,paint)
            canvas.drawCircle(24f,24f,5f,paint)
            for (i in 0..7) {
                canvas.save(); canvas.rotate(i*45f,24f,24f)
                canvas.drawLine(24f,6f,24f,11f,paint); canvas.restore()
            }
            stage = "image-bitmap"
            val icon = imageImpl.getDeclaredConstructor(Bitmap::class.java).apply { isAccessible=true }.newInstance(bitmap)
            stage = "visual-default-mask"
            val visual = visualType.getDeclaredConstructor(String::class.java,imageType,toneType,int)
                .apply { isAccessible=true }.newInstance("X红果设置",icon,toneType.getField("DEFAULT").get(null),VISUAL_DEFAULT_SECONDARY_TEXT)
            // Verify the actual initialized visual fields, not just constructor availability.
            require(visualType.getDeclaredField("a").apply { isAccessible = true }.get(visual) == "X红果设置")
            require(visualType.getDeclaredField("b").apply { isAccessible = true }.get(visual) == "")
            require(visualType.getDeclaredField("c").apply { isAccessible = true }.get(visual) === icon)
            stage = "external-action"
            val nativeAction = action.getDeclaredConstructor(String::class.java,slotType,int,visualType,bool)
                .apply { isAccessible=true }.newInstance(ID,slotType.getField("SECONDARY_ACTIONS").get(null),Int.MAX_VALUE,visual,true)
            stage = "external-source"
            val nativeSource = source.getDeclaredConstructor(externalType).apply { isAccessible=true }.newInstance(nativeAction)
            stage = "native-item"
            val nativeItem = item.getDeclaredConstructor(sourceType,bool,bool,dislikeType,bool,List::class.java,
                bool,bool,bool,String::class.java,bool).apply { isAccessible=true }
                .newInstance(nativeSource,true,false,null,false,emptyList<Any>(),false,false,false,"",false)
            stage = "verify-item-and-event"
            require(externalId.invoke(externalMethod.invoke(nativeItem)) == ID)
            val hostUnit = load("kotlin.Unit").getField("INSTANCE").get(null)
            val bound = NativeVideoMenuEntry(nativeItem,item,externalMethod,externalId,event,eventAction,actionEvent,eventId,f0,f1,hostUnit)
            val probeAction = actionEvent.getDeclaredConstructor(String::class.java).apply { isAccessible = true }.newInstance(ID)
            val probeEvent = event.getDeclaredConstructor(load(extPackage+".a")).apply { isAccessible = true }.newInstance(probeAction)
            require(bound.isOurItem(nativeItem) && bound.isOurEvent(probeEvent))
            LogUtil.info("原生菜单设置项创建成功: model="+item.name+" visualMask=2 secondaryText=non-null itemIdVerified=true eventVerified=true")
            LogUtil.incr("nativeVideoMenuSettingsBound")
            bound
            }.onFailure {
                val cause = unwrap(it)
                LogUtil.error("原生菜单设置项合同绑定失败: stage=$stage cause=" + cause.javaClass.name + " " + cause.message, cause)
            }.getOrNull()
        }
    }
}
