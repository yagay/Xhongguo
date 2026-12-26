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

/** Native external action validated against the DEX-discovered menu roles. */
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
    private val unit: Any,
    val row: Method,
    private val entryId:String,
    private val settingsAction:Boolean
) {
    data class Replacement(val items: List<*>, val callback: Any)
    private val invoke0 = f0.getMethod("invoke")
    private val invoke1 = f1.getMethod("invoke", Any::class.java)
    fun isOurItem(value: Any?): Boolean = value != null && itemType.isInstance(value) &&
        external.invoke(value)?.let { externalId.invoke(it) == entryId } == true
    private fun isOurEvent(value: Any?): Boolean = value != null && value.javaClass == eventType &&
        eventAction.get(value)?.let { it.javaClass == actionType && actionId.invoke(it) == entryId } == true
    /**
     * Compare the injected item's extension fields with live host items.
     * Never copy opaque values blindly: a unique, non-static field with the same
     * declaring class and type is required before any value can be reused.
     */
    private fun validateHostExtensions(items: List<*>): Boolean {
        val host = items.filterNotNull().firstOrNull { itemType.isInstance(it) && !isOurItem(it) }
            ?: return true
        // Only fields introduced by the constructor's extension parameters are relevant.
        // Comparing every reference field incorrectly rejects intentionally empty optional
        // fields (e.g. dislike scene) that also occur on official items.
        val prefixSize = MoreMenuEntryRoles.itemTail.size + 1
        val extensionTypes = itemType.declaredConstructors.map { it.parameterTypes.toList() }
            .filter { it.size in prefixSize..(prefixSize+4) }
            .filter { it.take(prefixSize).drop(1).map { type -> type.name } ==
                MoreMenuEntryRoles.itemTail.map { desc ->
                    when(desc) {
                        "Z" -> "boolean"
                        "Ljava/util/List;" -> "java.util.List"
                        "Ljava/lang/String;" -> "java.lang.String"
                        else -> desc.removePrefix("L").removeSuffix(";").replace('/','.')
                    }
                } }
            .singleOrNull()?.drop(prefixSize).orEmpty()
        if (extensionTypes.isEmpty()) return true
        return runCatching {
            for (type in extensionTypes) {
                val fields=itemType.declaredFields.filter {
                    !java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type==type
                }
                // Without an unambiguous field mapping, we cannot infer whether the
                // extra argument is required. Leave the verified item unchanged.
                if (fields.size != 1) continue
                val field=fields.single().apply { isAccessible=true }
                if (field.get(entry)==null && field.get(host)!=null) {
                    // Enum values are immutable singleton configuration roles. They can
                    // safely be reused; opaque per-item objects cannot.
                    if (!type.isEnum || java.lang.reflect.Modifier.isFinal(field.modifiers)) {
                        LogUtil.warn("原生菜单新增参数待适配: "+type.name)
                        return false
                    }
                    val value=field.get(host)
                    field.set(entry,value)
                    if (field.get(entry)!==value) return false
                    LogUtil.info("原生菜单动态映射枚举参数: "+type.name)
                }
            }
            true
        }.getOrDefault(false)
    }
    fun append(items: List<*>, dismiss: Any?, original: Any?, enabled: () -> Boolean,
               open: () -> Unit): Replacement? = runCatching {
        require(f0.isInstance(dismiss) && f1.isInstance(original))
        if (!validateHostExtensions(items)) return@runCatching null
        val appended = items.filterNot(::isOurItem) + entry
        val callback = Proxy.newProxyInstance(f1.classLoader,arrayOf(f1)) { proxy, method, args ->
            when (method.name) {
                "invoke" -> {
                    val value = args?.getOrNull(0)
                    if (isOurEvent(value)) {
                        if (enabled()) {
                            LogUtil.incr(if(settingsAction)"nativeVideoMenuSettingsClicked" else "nativeVideoMenuRevealClicked")
                            // Keep the official menu alive until native content mounting is attempted.
                            Handler(Looper.getMainLooper()).post {
                                if(settingsAction)NativeSettingsMenuHost.open({ invoke0.invoke(dismiss);Unit }) { open() }
                                else { runCatching { invoke0.invoke(dismiss) };open() }
                            }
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
        LogUtil.incr(if(settingsAction)"nativeVideoMenuSettingsAppended" else "nativeVideoMenuRevealAppended")
        Replacement(appended,callback)
    }.onFailure { LogUtil.error("原生菜单末尾入口准备失败", unwrap(it)) }.getOrNull()

    companion object {
        private const val ID = "com.yagay.xhongguo.settings"
        // fa5.d constructor is an optimized Kotlin default-argument constructor.
        // classes5.dex: mask bit 0x02 supplies the non-null secondary string ("").
        private const val VISUAL_DEFAULT_SECONDARY_TEXT = 0x02
        private val matchKey=NativeContractRegistry.Key("menu-entry",MoreMenuEntryRoles.Match::class.java)
        private fun loadType(loader:ClassLoader,desc:String):Class<*> = when(desc) {
            "Z"->java.lang.Boolean.TYPE
            "I"->Integer.TYPE
            "J"->java.lang.Long.TYPE
            else->Class.forName(desc.removePrefix("L").removeSuffix(";").replace('/','.'),false,loader)
        }

        fun accept(loader:ClassLoader,match:MoreMenuEntryRoles.Match):Boolean = runCatching {
            require(MoreMenuEntryRoles.Match.decode(match.encode())==match)
            val m=match.model
            fun type(desc:String)=loadType(loader,desc)
            val item=type(m.item);val ext=type(m.external);val visual=type(m.visual);val image=type(m.image)
            val sourceType=type(m.sourceType);val eventType=type(m.eventType)
            require(ext.isAssignableFrom(type(m.action)) && sourceType.isAssignableFrom(type(m.source)) &&
                image.isAssignableFrom(type(match.image.implementation)) && eventType.isAssignableFrom(type(m.actionEvent)))
            require(item.getDeclaredMethod(m.externalGetter).returnType==ext && ext.getMethod("getId").returnType==String::class.java &&
                type(m.actionEvent).getMethod("getItemId").returnType==String::class.java &&
                type(m.event).getDeclaredField(m.eventField).type==eventType)
            require(visual.getDeclaredField(m.titleField).type==String::class.java &&
                visual.getDeclaredField(m.secondaryField).type==String::class.java && visual.getDeclaredField(m.imageField).type==image)
            val itemPrefix=(listOf(m.sourceType)+MoreMenuEntryRoles.itemTail).map(::type)
            require(item.declaredConstructors.count { ctor ->
                val params=ctor.parameterTypes.toList()
                params.size in itemPrefix.size..(itemPrefix.size+4) &&
                    params.take(itemPrefix.size)==itemPrefix &&
                    params.drop(itemPrefix.size).all { !it.isPrimitive }
            }==1) { "No unique safe native menu item constructor" }
            type(m.action).getDeclaredConstructor(String::class.java,type(MoreMenuEntryRoles.SLOT),Integer.TYPE,visual,java.lang.Boolean.TYPE)
            type(m.source).getDeclaredConstructor(ext)
            visual.getDeclaredConstructor(String::class.java,image,type(MoreMenuEntryRoles.TONE),Integer.TYPE)
            type(m.event).getDeclaredConstructor(eventType)
            type(m.actionEvent).getDeclaredConstructor(String::class.java)
            type(match.image.implementation).getDeclaredConstructor(Bitmap::class.java)
            val composer=type(m.composer)
            require(composer.isInterface && composer.methods.count { java.lang.reflect.Modifier.isAbstract(it.modifiers) }>=12)
            val row=type(m.rowOwner).getDeclaredMethod(m.rowMethod,*MoreMenuEntryRoles.rowArgs(m.item,m.image,m.composer).map(::type).toTypedArray())
            require(java.lang.reflect.Modifier.isStatic(row.modifiers) && row.returnType==Void.TYPE)
            NativeContractRegistry.accept(loader,matchKey,match)
        }.getOrDefault(false)
        private fun unwrap(error: Throwable): Throwable {
            var cause = error
            while (cause is java.lang.reflect.InvocationTargetException && cause.targetException != null)
                cause = cause.targetException
            return cause
        }
        fun bind(loader: ClassLoader, f0: Class<*>, f1: Class<*>, reveal:Boolean=false): NativeVideoMenuEntry? {
            val match=NativeContractRegistry.get(loader,matchKey) ?: return null
            val id=if(reveal)"com.yagay.xhongguo.reveal_controls" else ID
            val title=if(reveal)"显示／隐藏控件" else "X红果设置"
            var stage = "resolve-contract"
            return runCatching {
            fun type(desc:String)=loadType(loader,desc)
            val m=match.model
            val item=type(m.item)
            val bool = Boolean::class.javaPrimitiveType!!
            val int = Int::class.javaPrimitiveType!!
            val slotType = type(MoreMenuEntryRoles.SLOT)
            val toneType = type(MoreMenuEntryRoles.TONE)
            val dislikeType = type(MoreMenuEntryRoles.DISLIKE)
            val imageType = type(m.image)
            val imageImpl = type(match.image.implementation)
            val visualType = type(m.visual)
            val externalType = type(m.external)
            val action = type(m.action)
            val sourceType = type(m.sourceType)
            val source = type(m.source)
            val event = type(m.event)
            val actionEvent = type(m.actionEvent)
            val eventAction = event.getDeclaredField(m.eventField).apply { isAccessible = true }
            val eventId = actionEvent.getMethod("getItemId").apply { require(returnType == String::class.java) }
            val externalMethod = item.getDeclaredMethod(m.externalGetter).apply { require(returnType==externalType); isAccessible=true }
            val externalId = externalType.getMethod("getId").apply { require(returnType==String::class.java) }
            require(imageType.isAssignableFrom(imageImpl) && externalType.isAssignableFrom(action) && sourceType.isAssignableFrom(source))
            stage = "bitmap"
            val bitmap = Bitmap.createBitmap(48,48,Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color=Color.WHITE; style=Paint.Style.STROKE; strokeWidth=3.5f; strokeCap=Paint.Cap.ROUND
            }
            if(reveal) {
                val eye=android.graphics.Path().apply { moveTo(5f,24f);quadTo(24f,4f,43f,24f);quadTo(24f,44f,5f,24f);close() }
                canvas.drawPath(eye,paint);canvas.drawCircle(24f,24f,5f,paint)
            } else {
            canvas.drawCircle(24f,24f,14f,paint)
            canvas.drawCircle(24f,24f,5f,paint)
            for (i in 0..7) {
                canvas.save(); canvas.rotate(i*45f,24f,24f)
                canvas.drawLine(24f,6f,24f,11f,paint); canvas.restore()
            }
            }
            stage = "image-bitmap"
            val icon = imageImpl.getDeclaredConstructor(Bitmap::class.java).apply { isAccessible=true }.newInstance(bitmap)
            stage = "visual-default-mask"
            val visual = visualType.getDeclaredConstructor(String::class.java,imageType,toneType,int)
                .apply { isAccessible=true }.newInstance(title,icon,toneType.getField("DEFAULT").get(null),VISUAL_DEFAULT_SECONDARY_TEXT)
            // Verify the actual initialized visual fields, not just constructor availability.
            require(visualType.getDeclaredField(m.titleField).apply { isAccessible = true }.get(visual) == title)
            require(visualType.getDeclaredField(m.secondaryField).apply { isAccessible = true }.get(visual) == "")
            require(visualType.getDeclaredField(m.imageField).apply { isAccessible = true }.get(visual) === icon)
            stage = "external-action"
            val nativeAction = action.getDeclaredConstructor(String::class.java,slotType,int,visualType,bool)
                .apply { isAccessible=true }.newInstance(id,slotType.getField("SECONDARY_ACTIONS").get(null),(if(reveal)Int.MAX_VALUE-1 else Int.MAX_VALUE),visual,true)
            stage = "external-source"
            val nativeSource = source.getDeclaredConstructor(externalType).apply { isAccessible=true }.newInstance(nativeAction)
            stage = "native-item"
            val prefix = listOf(sourceType,bool,bool,dislikeType,bool,List::class.java,
                bool,bool,bool,String::class.java,bool)
            val itemConstructors = item.declaredConstructors.filter { ctor ->
                val params=ctor.parameterTypes.toList()
                params.size in prefix.size..(prefix.size+4) &&
                    params.take(prefix.size)==prefix &&
                    params.drop(prefix.size).all { !it.isPrimitive }
            }
            // Match the real runtime signature, not a fixed constructor length.
            // Ambiguous overloads are rejected rather than selecting one arbitrarily.
            val itemCtor = itemConstructors.singleOrNull()
                ?: error("Ambiguous or unsupported native item constructors: "+itemConstructors.size)
            itemCtor.isAccessible=true
            val nativeArgs = mutableListOf<Any?>(nativeSource,true,false,null,false,emptyList<Any>(),
                false,false,false,"",false)
            repeat(itemCtor.parameterCount-prefix.size) { nativeArgs.add(null) }
            stage = "native-item-construct"
            val nativeItem = itemCtor.newInstance(*nativeArgs.toTypedArray())
            stage = "verify-item-and-event"
            require(externalId.invoke(externalMethod.invoke(nativeItem)) == id)
            val hostUnit = type("Lkotlin/Unit;").getField("INSTANCE").get(null)
            val composer=type(m.composer)
            require(composer.isInterface && composer.methods.count { java.lang.reflect.Modifier.isAbstract(it.modifiers) }>=12)
            val row=type(m.rowOwner).getDeclaredMethod(m.rowMethod,*MoreMenuEntryRoles.rowArgs(m.item,m.image,m.composer).map(::type).toTypedArray())
            val bound = NativeVideoMenuEntry(nativeItem,item,externalMethod,externalId,event,eventAction,actionEvent,eventId,f0,f1,hostUnit,row,id,!reveal)
            val probeAction = actionEvent.getDeclaredConstructor(String::class.java).apply { isAccessible = true }.newInstance(id)
            val probeEvent = event.getDeclaredConstructor(type(m.eventType)).apply { isAccessible = true }.newInstance(probeAction)
            require(bound.isOurItem(nativeItem) && bound.isOurEvent(probeEvent))
            LogUtil.info("原生菜单设置项创建成功: model="+item.name+" visualMask=2 secondaryText=non-null itemIdVerified=true eventVerified=true")
            LogUtil.incr(if(reveal)"nativeVideoMenuRevealBound" else "nativeVideoMenuSettingsBound")
            bound
            }.onFailure {
                val cause = unwrap(it)
                LogUtil.error("原生菜单设置项合同绑定失败: stage=$stage cause=" + cause.javaClass.name + " " + cause.message, cause)
            }.getOrNull()
        }
    }
}
