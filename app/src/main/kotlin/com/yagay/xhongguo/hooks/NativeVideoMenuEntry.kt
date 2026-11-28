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

/** Verified 7.4.2.32 native external action contract. No overlay or fake enum. */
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
    private fun isOurItem(value: Any?): Boolean = value != null && itemType.isInstance(value) &&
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
    }.onFailure { LogUtil.warn("原生菜单末尾入口准备失败: " + it.javaClass.simpleName) }.getOrNull()

    companion object {
        private const val ID = "com.yagay.xhongguo.settings"
        fun bind(loader: ClassLoader, item: Class<*>, f0: Class<*>, f1: Class<*>): NativeVideoMenuEntry? = runCatching {
            fun load(n: String) = Class.forName(n,false,loader)
            val base = "com.dragon.read.component.shortvideo.ssbiz.panel.more."
            val bool = Boolean::class.javaPrimitiveType!!
            val int = Int::class.javaPrimitiveType!!
            val slotType = load(base+"extension.MorePanelSlot")
            val toneType = load(base+"extension.MorePanelItemTone")
            val dislikeType = load(base+"state.MorePanelDislikeScene")
            val imageType = load("androidx.compose.ui.graphics.g1")
            val imageImpl = load("androidx.compose.ui.graphics.i")
            val visualType = load("fa5.d")
            val externalType = load("fa5.b")
            val action = load("fa5.b\$a")
            val sourceType = load("ha5.f")
            val source = load("ha5.f\$b")
            val event = load("ha5.b\$e")
            val actionEvent = load("fa5.a\$a")
            val eventAction = event.getDeclaredField("a").apply {
                require(type == load("fa5.a")); isAccessible = true
            }
            val eventId = actionEvent.getMethod("getItemId").apply { require(returnType == String::class.java) }
            val externalMethod = item.getDeclaredMethod("b").apply { require(returnType==externalType); isAccessible=true }
            val externalId = externalType.getMethod("getId").apply { require(returnType==String::class.java) }
            require(imageType.isAssignableFrom(imageImpl) && externalType.isAssignableFrom(action) && sourceType.isAssignableFrom(source))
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
            val icon = imageImpl.getDeclaredConstructor(Bitmap::class.java).apply { isAccessible=true }.newInstance(bitmap)
            val visual = visualType.getDeclaredConstructor(String::class.java,imageType,toneType,int)
                .apply { isAccessible=true }.newInstance("Xhongguo 设置",icon,toneType.getField("DEFAULT").get(null),0)
            val nativeAction = action.getDeclaredConstructor(String::class.java,slotType,int,visualType,bool)
                .apply { isAccessible=true }.newInstance(ID,slotType.getField("SECONDARY_ACTIONS").get(null),Int.MAX_VALUE,visual,true)
            val nativeSource = source.getDeclaredConstructor(externalType).apply { isAccessible=true }.newInstance(nativeAction)
            val nativeItem = item.getDeclaredConstructor(sourceType,bool,bool,dislikeType,bool,List::class.java,
                bool,bool,bool,String::class.java,bool).apply { isAccessible=true }
                .newInstance(nativeSource,true,false,null,false,emptyList<Any>(),false,false,false,"",false)
            require(externalId.invoke(externalMethod.invoke(nativeItem)) == ID)
            val hostUnit = load("kotlin.Unit").getField("INSTANCE").get(null)
            NativeVideoMenuEntry(nativeItem,item,externalMethod,externalId,event,eventAction,actionEvent,eventId,f0,f1,hostUnit)
        }.onFailure { LogUtil.warn("原生菜单设置项合同绑定失败: " + it.javaClass.simpleName + " " + it.message) }.getOrNull()
    }
}
