package com.yagay.xhongguo.hooks

import android.view.View
import android.view.ViewGroup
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
    private data class Change(val original: Values, val applied: Values)
    private data class Fields(val style: Field, val bias: Field, val topToTop: Field,
        val topToBottom: Field, val bottomToTop: Field, val bottomToBottom: Field,
        val goneTop: Field, val goneBottom: Field)
    private val saved = WeakHashMap<View, Change>()
    private val fields = WeakHashMap<Class<*>, Fields>()
    private val logged = WeakHashMap<ViewGroup, Boolean>()
    fun active(): Boolean = saved.isNotEmpty()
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
        if (read(p,f) == value) return
        f.style.setInt(p,value.style); f.bias.setFloat(p,value.bias)
        p.topMargin = value.top; p.bottomMargin = value.bottom
        f.goneTop.setInt(p,value.goneTop); f.goneBottom.setInt(p,value.goneBottom)
        v.layoutParams = p
    }
    private fun restore(v: View) {
        val old = saved.remove(v) ?: return
        runCatching {
            val p = v.layoutParams as? ViewGroup.MarginLayoutParams ?: return@runCatching
            val f = reflect(p) ?: return@runCatching
            val now = read(p,f)
            // Restore only fields still owned by us; host changes win.
            write(v, Values(
                if (now.style == old.applied.style) old.original.style else now.style,
                if (now.bias == old.applied.bias) old.original.bias else now.bias,
                if (now.top == old.applied.top) old.original.top else now.top,
                if (now.bottom == old.applied.bottom) old.original.bottom else now.bottom,
                if (now.goneTop == old.applied.goneTop) old.original.goneTop else now.goneTop,
                if (now.goneBottom == old.applied.goneBottom) old.original.goneBottom else now.goneBottom))
        }
    }
    fun restoreAll() { saved.keys.toList().forEach(::restore) }
    private fun belongs(v: View, root: View): Boolean {
        var p: View? = v
        while (p != null) { if (p === root) return true; p = p.parent as? View }
        return false
    }
    private fun groups(root: View): List<ViewGroup> {
        val result = ArrayList<ViewGroup>()
        val queue = java.util.ArrayDeque<View>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val v = queue.removeFirst()
            if (v is ViewGroup) {
                if (NativeMetadataAccess.extendsType(v.javaClass,CONSTRAINT)) result.add(v)
                for (i in 0 until v.childCount) v.getChildAt(i)?.let(queue::addLast)
            }
        }
        return result
    }
    /** Require the host's existing complete reciprocal vertical chain. */
    private fun chain(group: ViewGroup): List<View>? {
        val children = (0 until group.childCount).map { group.getChildAt(it) }
        if (children.size !in 2..12 || children.any { it.id <= 0 } ||
            children.map { it.id }.distinct().size != children.size) return null
        val byId = children.associateBy { it.id }
        val lp = children.associateWith { it.layoutParams as? ViewGroup.MarginLayoutParams ?: return null }
        val fs = lp.mapValues { reflect(it.value) ?: return null }
        val head = children.singleOrNull { fs.getValue(it).topToTop.getInt(lp.getValue(it)) == 0 } ?: return null
        val ordered = ArrayList<View>()
        var current = head
        while (true) {
            if (current in ordered) return null
            ordered.add(current)
            val p = lp.getValue(current); val f = fs.getValue(current)
            val nextId = f.bottomToTop.getInt(p)
            if (nextId <= 0) {
                if (f.bottomToBottom.getInt(p) != 0) return null
                break
            }
            val next = byId[nextId] ?: return null
            if (fs.getValue(next).topToBottom.getInt(lp.getValue(next)) != current.id) return null
            current = next
        }
        return ordered.takeIf { it.size == children.size }
    }
    fun update(rights: List<View>, hidden: Set<View>) {
        if (hidden.isEmpty()) { restoreAll(); return }
        val keep = mutableSetOf<View>()
        for (right in rights) {
            val relevant = hidden.filter { belongs(it,right) }
            if (relevant.isEmpty()) continue
            for (group in groups(right)) {
                val ordered = runCatching { chain(group) }.getOrNull() ?: continue
                // A whole direct interaction slot, not a hidden descendant
                // such as a label or count, must have disappeared.
                if (ordered.none { it in relevant && it.visibility == View.GONE }) continue
                if (ordered.none { it.visibility == View.VISIBLE }) continue
                val gap = (16f * group.resources.displayMetrics.density).roundToInt()
                for ((i,v) in ordered.withIndex()) {
                    val p = v.layoutParams as? ViewGroup.MarginLayoutParams ?: continue
                    val f = reflect(p) ?: continue
                    val now = read(p,f)
                    val old = saved[v]
                    val original = if (old != null && old.applied == now) old.original else now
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
                        saved[v] = Change(original,desired)
                    }.onFailure { LogUtil.warn("右侧控件紧凑排列: " + it.javaClass.simpleName) }
                }
                if (logged.put(group,true) == null) LogUtil.info("右侧控件紧凑排列: native chain slots=" + ordered.size)
            }
        }
        saved.keys.filter { it !in keep }.toList().forEach(::restore)
    }
}
