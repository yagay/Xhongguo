package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
import android.view.Gravity
import android.widget.LinearLayout
import com.yagay.xhongguo.LogUtil
import java.lang.reflect.Field
import java.util.WeakHashMap
import kotlin.math.roundToInt

/**
 * Pack only the native right interaction chain. Reference 7.4.2.32:
 * ShortSeriesRightView.t / u contain right interaction views; a45.l3.t
 * reconnects each child vertically using ConstraintSet. The default chain
 * spreads visible widgets across the full height even when one is GONE.
 * Keep host children attached and all click/lifecycle state intact.
 */
internal object RightControlPacking {
    private const val CONSTRAINT = "androidx.constraintlayout.widget.ConstraintLayout"
    private const val PARAMS = CONSTRAINT + "\$LayoutParams"
    private const val PACKED = 2
    private data class Values(val style: Int, val bias: Float, val top: Int, val bottom: Int,
                              val goneTop: Int, val goneBottom: Int)
    private data class Fields(val style: Field, val bias: Field, val topToTop: Field,
        val topToBottom: Field, val bottomToTop: Field, val bottomToBottom: Field,
        val goneTop: Field, val goneBottom: Field)
    private val saved=ViewLayoutLeaseStore<Values>(ViewLayoutMutation::scheduleRestore)
    private val fields = WeakHashMap<Class<*>, Fields>()
    private val logged = WeakIdentityStore<ViewGroup, Boolean>()
    private val unmatched = WeakIdentityStore<View, Boolean>()
    private data class LinearValues(val height:Int,val weight:Float,val top:Int,val bottom:Int)
    private val linearSaved=ViewLayoutLeaseStore<LinearValues>(ViewLayoutMutation::scheduleRestore)
    private const val gravityOwner="right-control-packing"
    fun active(): Boolean = saved.isNotEmpty() || linearSaved.isNotEmpty() || ViewMutationRegistry.gravityActive(gravityOwner)
    private fun reflect(p: ViewGroup.LayoutParams): Fields? = runCatching {
        if (!NativeMetadataAccess.extendsType(p.javaClass, PARAMS)) return@runCatching null
        fields.getOrPut(p.javaClass) {
            fun f(n: String, t: Class<*>): Field = p.javaClass.getField(n).also { require(it.type == t) }
            Fields(f("verticalChainStyle", Int::class.javaPrimitiveType!!),
                f("verticalBias", Float::class.javaPrimitiveType!!),
                f("topToTop", Integer.TYPE), f("topToBottom", Integer.TYPE),
                f("bottomToTop", Integer.TYPE), f("bottomToBottom", Integer.TYPE),
                f("goneTopMargin", Integer.TYPE), f("goneBottomMargin", Integer.TYPE))
        }
    }.getOrNull()
    private fun read(p: ViewGroup.MarginLayoutParams, f: Fields) = Values(
        f.style.getInt(p), f.bias.getFloat(p), p.topMargin, p.bottomMargin,
        f.goneTop.getInt(p), f.goneBottom.getInt(p))
    private fun write(v: View, value: Values) {
        val p = v.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val f = reflect(p) ?: return
        ViewLayoutMutation.update(v,p) { params->
            if(read(params,f)==value)false else {
                f.style.setInt(params,value.style);f.bias.setFloat(params,value.bias)
                params.topMargin=value.top;params.bottomMargin=value.bottom
                f.goneTop.setInt(params,value.goneTop);f.goneBottom.setInt(params,value.goneBottom)
                true
            }
        }
    }
    private fun merge(now:Values,original:Values,applied:Values)=Values(
        ReversibleFieldPolicy.baseline(now.style,original.style,applied.style),
        ReversibleFieldPolicy.baseline(now.bias,original.bias,applied.bias),
        ReversibleFieldPolicy.baseline(now.top,original.top,applied.top),
        ReversibleFieldPolicy.baseline(now.bottom,original.bottom,applied.bottom),
        ReversibleFieldPolicy.baseline(now.goneTop,original.goneTop,applied.goneTop),
        ReversibleFieldPolicy.baseline(now.goneBottom,original.goneBottom,applied.goneBottom))
    private fun restore(v:View) {
        runCatching {
            saved.restore(v) { old->
                val p=v.layoutParams as? ViewGroup.MarginLayoutParams ?: return@restore
                if(!old.matches(p))return@restore
                val f=requireNotNull(reflect(p))
                write(v,old.baseline(p,read(p,f),::merge))
            }
        }
    }
    private fun readLinear(p:LinearLayout.LayoutParams)=LinearValues(p.height,p.weight,p.topMargin,p.bottomMargin)
    private fun writeLinear(v:View,value:LinearValues) {
        val p=v.layoutParams as? LinearLayout.LayoutParams ?: return
        ViewLayoutMutation.update(v,p) { params->
            if(readLinear(params)==value)false else {
                params.height=value.height;params.weight=value.weight
                params.topMargin=value.top;params.bottomMargin=value.bottom
                true
            }
        }
    }
    private fun mergeLinear(now:LinearValues,old:LinearValues,applied:LinearValues)=LinearValues(
        ReversibleFieldPolicy.baseline(now.height,old.height,applied.height),
        ReversibleFieldPolicy.baseline(now.weight,old.weight,applied.weight),
        ReversibleFieldPolicy.baseline(now.top,old.top,applied.top),
        ReversibleFieldPolicy.baseline(now.bottom,old.bottom,applied.bottom))
    private fun restoreLinear(v:View) {
        runCatching {
            linearSaved.restore(v) { change->
                val p=v.layoutParams as? LinearLayout.LayoutParams ?: return@restore
                if(change.matches(p))writeLinear(v,change.baseline(p,readLinear(p),::mergeLinear))
            }
        }
    }
    private fun restoreGravity(group:LinearLayout) {
        runCatching { ViewMutationRegistry.releaseGravity(group,gravityOwner) }
    }
    fun restoreAll() {
        saved.keys().toList().forEach(::restore)
        linearSaved.keys().toList().forEach(::restoreLinear)
        ViewMutationRegistry.gravityViews(gravityOwner).forEach(::restoreGravity)
    }
    private fun belongs(v: View, root: View): Boolean {
        return UiTraversalEngine.contains(root,v)
    }
    private fun nativeGroups(root:View):List<ViewGroup> =
        UiTraversalEngine.current()?.memo(root,"right-native-groups") { discoverNativeGroups(root) } ?: discoverNativeGroups(root)
    private fun discoverNativeGroups(root:View):List<ViewGroup> {
        val legacy=listOf("t","u").mapNotNull { name ->
        runCatching {
            val field=ContractResolver.namedField(root.javaClass,name) ?: return@runCatching null
            if(!ViewGroup::class.java.isAssignableFrom(field.type))return@runCatching null
            (field.get(root) as? ViewGroup)?.takeIf { it!==root && belongs(it,root) &&
                ((it is LinearLayout && it.orientation==LinearLayout.VERTICAL) ||
                    (NativeMetadataAccess.extendsType(it.javaClass,CONSTRAINT) && runCatching { chain(it)!=null }.getOrDefault(false))) }
        }.getOrNull()
    }.distinct()
        if(legacy.isNotEmpty())return legacy
        if(!NativeRightControls.isRoot(root))return emptyList()
        val candidates=ArrayList<ViewGroup>()
        val queue=java.util.ArrayDeque<View>();queue.add(root)
        var seen=0
        while(queue.isNotEmpty() && seen++<512) {
            val v=queue.removeFirst() as? ViewGroup ?: continue
            if(NativeMetadataAccess.extendsType(v.javaClass,CONSTRAINT) && runCatching { chain(v)!=null }.getOrDefault(false))candidates.add(v)
            for(child in UiTraversalEngine.childList(v))queue.add(child)
        }
        return candidates.filter { outer->candidates.none { inner->inner!==outer && belongs(inner,outer) } }
    }
    /** Expose only the containment predicate needed by the author-group cleaner. */
    fun isPackingGroup(root:View,candidate:View):Boolean = nativeGroups(root).any { it===candidate }
    /** Direct children of a verified reciprocal native interaction chain.
     * Used to claim a complete icon + count branch only after role validation. */
    fun actionSlots(root:View):List<View> = nativeGroups(root).flatMap { group->
        if(group is LinearLayout && group.orientation==LinearLayout.VERTICAL)
            (0 until group.childCount).map { group.getChildAt(it) }
        else runCatching { chain(group).orEmpty() }.getOrDefault(emptyList())
    }.distinct()
    /** Promote only a single-action branch, never a wrapper containing another visible action. */
    fun slotFor(right:View,target:View):View {
        for(group in nativeGroups(right)) {
            if(!belongs(target,group)||target===group)continue
            var child=target
            while(child.parent!==group) {
                val wrapper=child.parent as? ViewGroup ?: break
                if(wrapper===right || (0 until wrapper.childCount).any {
                        wrapper.getChildAt(it)!==child && wrapper.getChildAt(it).visibility==View.VISIBLE })break
                child=wrapper
            }
            if(child.parent===group)return child
        }
        return target
    }
    private fun groups(root:View):List<ViewGroup> =
        (nativeGroups(root)+UiTraversalEngine.collect(root).filterIsInstance<ViewGroup>()
            .filter { NativeMetadataAccess.extendsType(it.javaClass,CONSTRAINT) }).distinct()
    /** Require the host's existing complete reciprocal vertical chain. */
    private fun chain(group: ViewGroup): List<View>? {
        val children=(0 until group.childCount).map { group.getChildAt(it) }.filter { it.id>0 }
        if(children.size !in 2..24 || children.map { it.id }.distinct().size!=children.size)return null
        val lp=children.mapNotNull { v -> (v.layoutParams as? ViewGroup.MarginLayoutParams)?.takeIf { reflect(it)!=null }?.let { v to it } }.toMap()
        val fs=lp.mapValues { reflect(it.value) ?: return null }
        val byId=lp.keys.associateBy { it.id }
        fun parentId(id:Int)=id==0 || (group.id>0 && id==group.id)
        val head=lp.keys.singleOrNull {
            val p=lp.getValue(it); val f=fs.getValue(it)
            parentId(f.topToTop.getInt(p)) && f.bottomToTop.getInt(p) in byId
        } ?: return null
        val ordered = ArrayList<View>()
        var current = head
        while (true) {
            if (current in ordered) return null
            ordered.add(current)
            val p = lp.getValue(current); val f = fs.getValue(current)
            val nextId = f.bottomToTop.getInt(p)
            if (nextId <= 0) {
                if (!parentId(f.bottomToBottom.getInt(p))) return null
                break
            }
            val next = byId[nextId] ?: return null
            if (fs.getValue(next).topToBottom.getInt(lp.getValue(next)) != current.id) return null
            current = next
        }
        return ordered.takeIf { it.size>=2 }
    }
    fun update(rights:List<View>,hidden:Set<View>,scoped:Boolean=false) {
        fun affected(v:View)=!scoped || rights.any { belongs(v,it) }
        if(hidden.isEmpty() && !scoped) { restoreAll();return }
        val keep = mutableSetOf<View>()
        val keepLinear=mutableSetOf<View>()
        val keepGravity=mutableSetOf<LinearLayout>()
        for (right in rights) {
            val relevant = hidden.filter { belongs(it,right) }
            if (relevant.isEmpty()) continue
            var matched=false
            val native=nativeGroups(right)
            val slots=relevant.map { slotFor(right,it) }.toSet()
            for (group in groups(right)) {
                val gap=(16f*group.resources.displayMetrics.density).roundToInt()
                if(group is LinearLayout && group.orientation==LinearLayout.VERTICAL && group in native) {
                    val items=(0 until group.childCount).map { group.getChildAt(it) }
                    if(items.none { it in slots && it.visibility==View.GONE } || items.none { it.visibility==View.VISIBLE })continue
                    matched=true; keepGravity.add(group)
                    val originalGravity=ViewMutationRegistry.gravityBaseline(group)
                    val desiredGravity=(originalGravity and Gravity.VERTICAL_GRAVITY_MASK.inv()) or Gravity.BOTTOM
                    ViewMutationRegistry.claimGravity(group,gravityOwner,desiredGravity)
                    var previousVisible=false
                    for(v in items) {
                        val p=v.layoutParams as? LinearLayout.LayoutParams ?: continue
                        val now=readLinear(p); val old=linearSaved[v]
                        val original=old?.baseline(p,now,::mergeLinear) ?: now
                        val visible=v.visibility==View.VISIBLE
                        val desired=original.copy(height=if(original.weight>0f || original.height==0)ViewGroup.LayoutParams.WRAP_CONTENT else original.height,
                            weight=0f,top=if(visible && previousVisible)gap else 0,bottom=0)
                        if(visible)previousVisible=true
                        keepLinear.add(v); writeLinear(v,desired); linearSaved[v]=LayoutLease(p,original,desired)
                    }
                    if(logged.put(group,true)==null)LogUtil.info("右侧控件紧凑排列: native linear slots="+items.size)
                    continue
                }
                val ordered=runCatching { chain(group) }.getOrNull() ?: continue
                if(ordered.none { it in slots && it.visibility==View.GONE })continue
                if(ordered.none { it.visibility==View.VISIBLE })continue
                matched=true
                for ((i,v) in ordered.withIndex()) {
                    val p = v.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                    val f = reflect(p) ?: continue
                    val now = read(p,f)
                    val old = saved[v]
                    val original=old?.baseline(p,now,::merge) ?: now
                    // Packed chain anchored at its original bottom edge.
                    // A visible successor receives a fixed gap even if the
                    // preceding slot is GONE; no spread or empty weight.
                    val desired = original.copy(
                        style = if (i == 0) PACKED else original.style,
                        bias = if (i == 0) 1f else original.bias,
                        top = if (i == 0) original.top else gap,
                        bottom = if (i == ordered.lastIndex) original.bottom else 0,
                        goneTop = if (i == 0) original.goneTop else gap,
                        goneBottom = if (i == ordered.lastIndex) original.goneBottom else 0)
                    keep.add(v)
                    runCatching {
                        if (desired != now) write(v,desired)
                        saved[v]=LayoutLease(p,original,desired)
                    }.onFailure { LogUtil.warn("右侧控件紧凑排列: " + it.javaClass.simpleName) }
                }
                if (logged.put(group,true) == null) LogUtil.info("右侧控件紧凑排列: native chain slots=" + ordered.size)
            }
            if(!matched && unmatched.put(right,true)==null) {
                val route=relevant.joinToString(";") { v ->
                    var p:View?=v
                    val names=mutableListOf<String>()
                    while(p!=null && p!==right && names.size<8) {
                        val current=p ?: break
                        names.add(current.javaClass.name+"#"+current.id+"("+current.visibility+")")
                        p=current.parent as? View
                    }
                    names.joinToString(" > ")
                }
                val layout=native.joinToString(";") { g ->
                    g.javaClass.name+"["+(0 until g.childCount).joinToString(",") { i ->
                        val v=g.getChildAt(i)
                        val p=v.layoutParams as? ViewGroup.MarginLayoutParams
                        val f=p?.let(::reflect)
                        val links=if(p!=null && f!=null) ":T="+f.topToTop.getInt(p)+"/"+f.topToBottom.getInt(p)+":B="+f.bottomToTop.getInt(p)+"/"+f.bottomToBottom.getInt(p) else ""
                        v.javaClass.simpleName+"#"+v.id+":"+v.visibility+links
                    }+"]"
                }
                LogUtil.info("右侧控件紧凑排列未命中: route="+route+" native="+layout)
            }
        }
        saved.keys().filter { affected(it) && it !in keep }.toList().forEach(::restore)
        linearSaved.keys().filter { affected(it) && it !in keepLinear }.toList().forEach(::restoreLinear)
        ViewMutationRegistry.gravityViews(gravityOwner).filter { affected(it) && it !in keepGravity }.forEach(::restoreGravity)
    }
}
