package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.MainHook
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.SurfaceAllowlist
import io.github.libxposed.api.XposedInterface.Hooker
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Copy the audited presentation before the UI lambda is constructed.
 * No writes to final fields, no Compose masks, no ViewModel mutation. */
internal object MineShortcutCleaner {
    private const val ROUTE = "mine-native-shortcuts"
    private data class Binding(
        val ctor: Constructor<*>, val model: Class<*>, val id: Field, val title: Field,
        val group: Class<*>, val groupItems: Field, val groupCtor: Constructor<*>,
        val single: Class<*>, val singleItem: Field, val more: Class<*>,
        val presentationCopy: MineShortcutPresentationCopy, val upstream: Constructor<*>?, val bannerModel: Class<*>?
    )
    private val key = NativeContractRegistry.Key("mine-shortcuts", Binding::class.java)

    fun accept(loader: ClassLoader, match: MineShortcutRoles.Match): Boolean = runCatching {
            fun load(desc: String):Class<*> = when(desc) {
                "Z"->java.lang.Boolean.TYPE;"F"->java.lang.Float.TYPE;"I"->Integer.TYPE
                "J"->java.lang.Long.TYPE;"D"->java.lang.Double.TYPE
                else->Class.forName(desc.removePrefix("L").removeSuffix(";").replace('/', '.'), false, loader)
            }
            fun field(owner: Class<*>, name: String, expected: Class<*>) =
                owner.getDeclaredField(name).apply {
                    require(type == expected && Modifier.isFinal(modifiers) && !Modifier.isStatic(modifiers))
                    isAccessible = true
                }
            require(MineShortcutRoles.Match.decode(match.encode()) == match)
            val model = load(match.model)
            val group = load(match.group)
            val single = load(match.single)
            val more = load(match.more)
            val enumType = load(MineShortcutRoles.ITEM_ID)
            val presentation = load(match.parameters.first())
            val prompt = load(match.prompt)
            val lambda = load(match.capture)
            require(enumType.isEnum && group.interfaces.toSet().intersect(single.interfaces.toSet())
                .intersect(more.interfaces.toSet()).size == 1)
            val title = field(model, match.title, String::class.java)
            val id = field(model, match.itemId, enumType)
            val groupItems = field(group, match.groupItems, List::class.java)
            val singleItem = field(single, match.singleItem, model)
            val groupCtor = group.getDeclaredConstructor(List::class.java).apply { isAccessible = true }
            val presentationCopy = MineShortcutPresentationCopy(presentation, prompt, match.presentationFields)
            field(lambda, match.captureField, presentation)
            val parameters=match.parameters.map(::load)
            require(ComposeRuntimeRoles.readableState(parameters[4]) && ComposeRuntimeRoles.readableState(parameters[5]))
            if(parameters.size==16)require(ComposeRuntimeRoles.readableState(parameters[12]))
            val ctor = lambda.getDeclaredConstructor(*parameters.toTypedArray()).apply { isAccessible = true }
            val upstream=match.upstream?.let { name->
                val owner=load(name)
                val types=match.upstreamParameters.map(::load)
                require(types.count { it==presentation }==1 &&
                    owner.declaredFields.count { it.type==presentation && Modifier.isFinal(it.modifiers) &&
                        !Modifier.isStatic(it.modifiers) }==1)
                owner.getDeclaredConstructor(*types.toTypedArray()).apply { isAccessible=true }
            }
            NativeContractRegistry.accept(loader,key,Binding(ctor,model,id,title,group,groupItems,groupCtor,single,singleItem,more,presentationCopy,upstream,match.bannerModel?.let(::load))) { old,new->
                old.copy(presentationCopy=new.presentationCopy)==new && old.presentationCopy.samePhysical(new.presentationCopy)
            }
        }.getOrDefault(false)

    fun install(module: MainHook, loader: ClassLoader, audit: HookBindingAudit,
                selection: () -> MineUiCleaner.Selection, discover: (Set<String>) -> Unit): Boolean {
        val binding = NativeContractRegistry.get(loader,key) ?: return false
        val (ctor,model,id,title,group,groupItems,groupCtor,single,singleItem,more,presentationCopy,upstream,bannerModel) = binding
        val presentation = ctor.parameterTypes.first()
        return try {
            val disabled = AtomicBoolean(false)
            val failures = AtomicInteger()
            val seenUnknown = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
            var lastSignature = ""
            data class Replacement(val args:Array<Any?>,val removed:Set<String>)
            fun unknown(stage: String, item: Any?) {
                val type = item?.javaClass?.name ?: "null"
                if (seenUnknown.add("$stage:$type"))
                    LogUtil.warn("我的页面精简: 保留未知入口 stage=$stage type=$type")
            }
            val triggered = FeatureTrace.counter(ROUTE, Stage.TRIGGERED, "presentation constructor")
            val applied = FeatureTrace.counter(ROUTE, Stage.TRIGGERED, "filtered model passed to native constructor")
            fun bind(target:Constructor<*>,index:Int,outer:Boolean):Boolean = audit.attempt(ROUTE, target.toGenericString()) {
                NativeHookRegistrar.install(module,target,if(outer)"xh_mine_shortcut_header_constructor" else "xh_mine_shortcut_ui_constructor",Hooker { chain ->
                        val snapshot=selection()
                        val selected=snapshot.shortcuts
                        val allowed=snapshot.shortcutAllow
                        if (disabled.get()) return@Hooker chain.proceed()
                        triggered.incrementAndGet()
                        val replacement = try {
                            val original = chain.getArg(index)
                            if (original == null) {
                                LogUtil.incr("mineShortcutNullPresentation")
                                null
                            } else {
                                require(original.javaClass == presentation) { "presentation type=" + original.javaClass.name }
                                val source = presentationCopy.items(original)
                                val removed = ArrayList<String>()
                                val observed = ArrayList<String>()
                                fun keep(item: Any?): Boolean {
                                    if (item == null || item.javaClass != model) {
                                        unknown("child", item)
                                        return true
                                    }
                                    val enumName=(id.get(item) as? Enum<*>)?.name
                                    val titleText=title.get(item) as? String
                                    val record=MineMenuPolicy.shortcutLabel(enumName,titleText) ?: MineMenuPolicy.nativeShortcutRecord(enumName,titleText)
                                    val label=record?.let(MineMenuPolicy::recordToken)
                                    if(record!=null)observed.add(record)
                                    val protected=allowed!=null && MineMenuPolicy.drawerLabel(titleText) in MineMenuPolicy.protectedDrawer
                                    val hide=when {
                                        protected -> false
                                        allowed==null || label in com.yagay.xhongguo.AdCleanupPolicy.minePromotionKeys.mapNotNull(MineMenuPolicy::token) ->
                                            SurfaceAllowlist.hide(label,selected,false)
                                        else -> SurfaceAllowlist.hide(label,allowed,true)
                                    }
                                    if(!hide)return true
                                    removed.add(label ?: "<unknown>")
                                    return false
                                }
                                val filtered = ArrayList<Any?>()
                                for (entry in source) {
                                    when (entry?.javaClass) {
                                        group -> {
                                            // Shortcut group is not the independent large banner.
                                            val children = groupItems.get(entry) as? List<*>
                                            if (children == null) {
                                                unknown("group-list", entry)
                                                filtered.add(entry)
                                            } else {
                                                val kept = children.filter { child ->
                                                    if (bannerModel != null && child?.javaClass == bannerModel) {
                                                        if ("推广横幅" in selected) {
                                                            removed.add("推广横幅")
                                                            false
                                                        } else true
                                                    } else keep(child)
                                                }
                                                if (kept.size == children.size) filtered.add(entry)
                                                else if (kept.isNotEmpty()) filtered.add(groupCtor.newInstance(kept))
                                            }
                                        }
                                        single -> if (keep(singleItem.get(entry))) filtered.add(entry)
                                        more -> {
                                            observed.add("更多功能")
                                            if (SurfaceAllowlist.hide("更多功能",allowed ?: selected,allowed!=null)) removed.add("更多功能")
                                            else filtered.add(entry)
                                        }
                                        else -> { unknown("entry", entry); filtered.add(entry) }
                                    }
                                }
                                discover(observed.toSet())
                                // Empty shortcut list must preserve the original non-null native prompt model.
                                if (removed.isEmpty()) null else {
                                    val copy = presentationCopy.copy(original, filtered)
                                    require(chain.args.size == target.parameterCount) { "constructor argument count=" + chain.args.size }
                                    val args = chain.args.toTypedArray()
                                    args[index] = copy
                                    val sig = outer.toString()+":"+observed.sorted().joinToString(",") + ":" + removed.sorted().joinToString(",") + ":" + filtered.size
                                    synchronized(this) {
                                        if (sig != lastSignature) {
                                            lastSignature = sig
                                            LogUtil.info("我的页面精简: 构造展示模型 upstream=$outer observed=$observed removed=$removed groups=${source.size}->${filtered.size} nativeEmpty=${filtered.isEmpty()}")
                                        }
                                    }
                                    LogUtil.incr("mineShortcutPresentationPrepared")
                                    Replacement(args,removed.toSet())
                                }
                            }
                        } catch (e: Throwable) {
                            val count = failures.incrementAndGet()
                            FeatureTrace.route(ROUTE, Stage.ERROR, "presentation copy: " + e.javaClass.simpleName)
                            LogUtil.error("我的页面精简: 构造展示模型准备失败 count=$count", e)
                            if (count >= 3 && disabled.compareAndSet(false, true)) {
                                FeatureTrace.route(ROUTE, Stage.ISOLATED, "presentation copy failure limit")
                                LogUtil.incr("mineShortcutProtectionDisabled")
                            }
                            null
                        }
                        // Call original constructor exactly once. Its final capture
                        // owns the independent model for all subsequent recompositions.
                        if (replacement == null) chain.proceed() else {
                            val result = chain.proceed(replacement.args)
                            if ("推广横幅" in replacement.removed && bannerModel != null)
                                LogUtil.incr("mineShortcutBannerSuppressed")
                            replacement.removed.forEach { label ->
                                MineMenuPolicy.shortcuts.keys.filter { MineMenuPolicy.token(it)==label }.forEach { key ->
                                    FeatureTrace.featureBatched(key,Stage.TRIGGERED,"native captured presentation excludes "+label,ROUTE)
                                }
                            }
                            failures.set(0)
                            applied.incrementAndGet()
                            LogUtil.incr("mineShortcutPresentationFiltered")
                            result
                        }
                    })
            }
            val outerBound=upstream?.let { bind(it,it.parameterTypes.indexOf(presentation),true) }==true
            val bound=bind(ctor,0,false)
            if (bannerModel != null && (outerBound || bound))
                FeatureTrace.featureBatched("mine_hide_banner",Stage.REGISTERED,"shortcut banner model="+bannerModel.name,ROUTE)
            if (bound) LogUtil.info("我的页面精简: 已注册 DEX 快捷入口展示构造器 " + ctor.declaringClass.name + " sharedHeader="+outerBound)
            if(!outerBound)FeatureTrace.route(ROUTE,Stage.MISSING,"shared header unavailable; inner presentation only")
            bound || outerBound
        } catch (e: Throwable) {
            FeatureTrace.route(ROUTE, Stage.MISSING, "presentation binding: " + e.javaClass.simpleName)
            LogUtil.error("我的页面精简: 快捷入口绑定失败", e)
            false
        }
    }
}

internal class MineShortcutPresentationCopy(presentation: Class<*>, prompt: Class<*>, fieldNames: List<String>) {
    private fun field(owner: Class<*>, name: String, type: Class<*>) = owner.getDeclaredField(name).apply {
        require(this.type == type && Modifier.isFinal(modifiers) && !Modifier.isStatic(modifiers))
        isAccessible = true
    }

    private val entries = field(presentation, fieldNames[0], List::class.java)
    private val promptField = field(presentation, fieldNames[1], prompt)
    private val metadata = listOf(promptField) + fieldNames.drop(2).map { field(presentation, it, java.lang.Boolean.TYPE) }
    private val constructor = presentation.getDeclaredConstructor(
        *(listOf(entries.type) + metadata.map { it.type }).toTypedArray()
    ).apply { isAccessible = true }

    fun samePhysical(other:MineShortcutPresentationCopy)=entries==other.entries && metadata==other.metadata && constructor==other.constructor

    fun items(model: Any): List<*> = entries.get(model) as? List<*> ?: error("presentation list missing")

    fun copy(model: Any, replacement: List<*>): Any {
        // The native presentation constructor requires a non-null prompt model.
        // Preserve its original instance even when all shortcut entries are filtered.
        val preserved = metadata.map { it.get(model) }
        val copy = constructor.newInstance(*(listOf(replacement) + preserved).toTypedArray())
        require(items(copy) === replacement && promptField.get(copy) === preserved.first() &&
            metadata.drop(1).map { it.get(copy) } == preserved.drop(1))
        return copy
    }
}
