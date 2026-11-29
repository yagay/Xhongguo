package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.MineMenuPolicy
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Activity
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap
import com.yagay.xhongguo.LogUtil

/** Scoped, reversible cleanup for Mine shortcut cells and the right drawer.
 * Never mutates arbitrary adapter data or hides a whole unverified window.
 */
internal object MineUiCleaner {
    private const val MAIN = "com.dragon.read.pages.main.MainFragmentActivity"
    private val policy = com.yagay.xhongguo.MineMenuPolicy
    @Volatile private var shortcutSelection = emptySet<String>()
    @Volatile private var drawerSelection = emptySet<String>()
    @Volatile private var hideAds = false
    private data class Saved(val visibility: Int, val label: String, val drawer: Boolean,
        val height: Int?, val margins: IntArray?, val params: ViewGroup.LayoutParams?,
        val parentRef: WeakReference<View>)
    private val rows = WeakHashMap<View, Saved>()
    private val adStates = Collections.synchronizedMap(WeakHashMap<View, Int>())
    private var minePage = WeakReference<ViewGroup>(null)
    private var lastDiagnosticAt = 0L
    private var lastAdScanAt = 0L
    private var lastDrawerSignature = ""
    private var lastShortcutSignature = ""
    private var lastScanEvidenceAt = 0L
    fun active(): Boolean = shortcutSelection.isNotEmpty() || drawerSelection.isNotEmpty() || hideAds
    fun isMain(activity: Activity?): Boolean {
        if (activity == null || activity.isFinishing || activity.isDestroyed) return false
        var type: Class<*>? = activity.javaClass
        while (type != null) {
            if (type.name == MAIN) return true
            type = type.superclass
        }
        return false
    }
    fun configure(shortcuts: Set<String>, drawer: Set<String>, ads: Boolean) {
        val changedShortcuts = shortcutSelection != shortcuts
        val changedDrawer = drawerSelection != drawer
        val restoreAds = hideAds && !ads
        shortcutSelection = shortcuts.toSet()
        drawerSelection = drawer.toSet()
        hideAds = ads
        val restoreAction = Runnable {
            // Re-evaluate the whole verified group after a selection change,
            // so the last visible shortcut can still be independently hidden.
            if (changedShortcuts || changedDrawer) restoreRows { _, saved ->
                if (saved.drawer) changedDrawer else changedShortcuts
            }
            if (restoreAds && !hideAds) restore(adStates)
            if (!active()) minePage.clear()
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) restoreAction.run()
        else android.os.Handler(android.os.Looper.getMainLooper()).post(restoreAction)
    }
    private fun restore(states: MutableMap<View, Int>) {
        val snapshot = synchronized(states) { states.entries.map { it.key to it.value }.also { states.clear() } }
        for ((view, visibility) in snapshot) runCatching {
            ViewMutationRegistry.release(view,"mine-ad") { view.visibility = it }
            view.requestLayout()
        }
    }
    private fun hide(view: View, states: MutableMap<View, Int>, reason: String) {
        if (view.visibility == View.GONE) return
        synchronized(states) { if (!states.containsKey(view)) states[view] = view.visibility }
        ViewMutationRegistry.hide(view,"mine-ad") { view.visibility = it }
        view.requestLayout()
        (view.parent as? View)?.requestLayout()
        LogUtil.info("我的页面精简: 已隐藏 " + reason)
        LogUtil.incr("mineUiHidden")
    }
    private fun normalized(text: CharSequence?) = policy.normalize(text)
    private fun isDescendant(child: View, ancestor: ViewGroup): Boolean {
        var node: View? = child
        repeat(25) { if (node === ancestor) return true; node = node?.parent as? View }
        return false
    }
    private fun collectVisibleText(root: View, limit: Int = 1800): List<TextView> =
        collectText(root, limit, false)
    private fun collectText(root: View, limit: Int, includeHidden: Boolean): List<TextView> {
        val result = ArrayList<TextView>()
        val queue = java.util.ArrayDeque<View>()
        queue.add(root)
        var inspected = 0
        while (queue.isNotEmpty() && inspected++ < limit) {
            val v = queue.removeFirst()
            if (!includeHidden && (v.visibility != View.VISIBLE || !v.isShown)) continue
            if (v is TextView && v.text.isNotBlank()) result.add(v)
            if (v is ViewGroup) for (i in 0 until v.childCount) queue.add(v.getChildAt(i))
        }
        return result
    }
    private fun rect(v: View): android.graphics.Rect {
        val xy = IntArray(2)
        v.getLocationOnScreen(xy)
        return android.graphics.Rect(xy[0], xy[1], xy[0] + v.width, xy[1] + v.height)
    }
    private fun recycler(v: View?): Boolean {
        var c: Class<*>? = v?.javaClass
        while (c != null) {
            if (c.name == "androidx.recyclerview.widget.RecyclerView") return true
            c = c.superclass
        }
        return false
    }
    private fun restoreRows(predicate: (View, Saved) -> Boolean) {
        val snapshot = rows.entries.filter { predicate(it.key, it.value) }.map { it.key to it.value }
        for ((view, saved) in snapshot) {
            rows.remove(view)
            runCatching {
                val lp = view.layoutParams
                if (lp != null && lp === saved.params && saved.height != null && lp.height == 0) {
                    lp.height = saved.height
                    if (lp is ViewGroup.MarginLayoutParams && saved.margins != null) {
                        val m = saved.margins
                        lp.topMargin = m[0]; lp.bottomMargin = m[1]
                    }
                    view.layoutParams = lp
                }
                if(!ViewMutationRegistry.release(view,"mine-row") { view.visibility=it } &&
                    !ViewMutationRegistry.owns(view) && view.visibility==View.GONE)view.visibility=saved.visibility
                view.requestLayout()
            }
        }
    }
    /** Restore a recycled cell BEFORE the host binds its new data. */
    fun hasOwnedRows():Boolean=rows.isNotEmpty()
    fun beforeBind(item: View?) {
        if (item == null || rows.isEmpty()) return
        restoreRows { view, _ -> view === item || item is ViewGroup && isDescendant(view, item) }
    }
    private fun hideRow(view: View, label: String, drawer: Boolean) {
        if (view.visibility != View.VISIBLE || rows.containsKey(view)) return
        val lp = view.layoutParams
        val collapse = recycler(view.parent as? View) && lp != null
        val margins = if (collapse && lp is ViewGroup.MarginLayoutParams)
            intArrayOf(lp.topMargin, lp.bottomMargin) else null
        rows[view] = Saved(view.visibility, label, drawer, if (collapse) lp?.height else null, margins,
            if (collapse) lp else null, WeakReference(view.parent as? View))
        if (collapse && lp != null) {
            lp.height = 0
            if (lp is ViewGroup.MarginLayoutParams) { lp.topMargin = 0; lp.bottomMargin = 0 }
            view.layoutParams = lp
        }
        ViewMutationRegistry.hide(view,"mine-row") { view.visibility=it }
        view.requestLayout()
        LogUtil.info("我的页面精简: " + (if (drawer) "右侧菜单" else "快捷入口") +
            " 已隐藏 " + label + " class=" + view.javaClass.name + " recycler=" + collapse)
        if(view.visibility!=View.VISIBLE) {
            val keys=if(drawer)MineMenuPolicy.drawer else MineMenuPolicy.shortcuts
            keys.filterValues { it==label }.keys.forEach { FeatureTrace.feature(it,Stage.APPLIED,view.javaClass.name,"mine-ui-row") }
        }
        LogUtil.incr(if (drawer) "mineDrawerHidden" else "mineShortcutHidden")
    }
    private fun ancestors(view: View): List<ViewGroup> {
        val result = ArrayList<ViewGroup>()
        var p = view.parent as? ViewGroup
        repeat(20) {
            val g = p ?: return result
            result.add(g); p = g.parent as? ViewGroup
        }
        return result
    }
    private fun findShortcutContainer(root: View, labels: List<TextView>): ViewGroup? {
        // Two or more aligned, exact shortcut labels in a compact horizontal group.
        val known = labels.filter { normalized(it.text) in policy.shortcuts.values }
        val pageLabels = labels.map { normalized(it.text) }.toSet()
        val profile = "编辑资料" in pageLabels ||
            ("我的" in pageLabels && pageLabels.any { it in setOf("我的收藏", "观看历史", "历史", "收藏", "预约") })
        if (!profile) return null
        val width = root.width
        val density = root.resources.displayMetrics.density
        if (width <= 0) return null
        return known.flatMap { ancestors(it) }.distinct().filter { group ->
            group.width >= width * .45f && group.height in (26*density).toInt()..(220*density).toInt() &&
                group.isShown && group.isAttachedToWindow &&
                policy.confirmedShortcuts(known.filter { isDescendant(it, group) }.map { normalized(it.text) }.toSet()) &&
                known.filter { isDescendant(it, group) }.let { inside ->
                    val bounds = inside.map(::rect)
                    bounds.maxOf { it.centerY() } - bounds.minOf { it.centerY() } < 38*density &&
                        bounds.maxOf { it.centerX() } - bounds.minOf { it.centerX() } > 25*density
                }
        }.minByOrNull { it.width.toLong() * it.height }
    }
    private fun findMinePage(row: ViewGroup, screenHeight: Int, screenWidth: Int): ViewGroup? =
        ancestors(row).firstOrNull { it.width >= screenWidth * .65f && it.height >= screenHeight * .45f &&
            it.javaClass.name != "com.android.internal.policy.DecorView" } ?: row.parent as? ViewGroup
    private fun shortcutCell(label: TextView, container: ViewGroup): View? {
        val density = label.resources.displayMetrics.density
        var best: View? = null
        for (group in ancestors(label)) {
            if (group === container || !isDescendant(group, container)) break
            val known = collectText(group, 160, true).map { normalized(it.text) }
                .filter { it in policy.shortcuts.values }.distinct()
            if (known.size != 1 || group.width > container.width * .78f || group.height > 220*density) break
            if (group.width >= 30*density && group.height >= 24*density &&
                (group.isClickable || group.parent === container || group.childCount > 1)) best = group
        }
        return best
    }
    private fun cleanShortcuts(decor: View, labels: List<TextView>) {
        val container = findShortcutContainer(decor, labels) ?: return
        findMinePage(container, decor.height, decor.width)?.let { minePage = WeakReference(it) }
        val inside = labels.filter { isDescendant(it, container) && normalized(it.text) in policy.shortcuts.values }
        val signature = inside.map { normalized(it.text) }.distinct().sorted().joinToString(",")
        if (signature != lastShortcutSignature) {
            lastShortcutSignature = signature
            LogUtil.info("我的页面精简: 快捷入口识别=" + signature)
        }
        val candidates = inside.filter { normalized(it.text) in shortcutSelection }.mapNotNull { label ->
            shortcutCell(label, container)?.let { it to normalized(label.text) }
        }.distinctBy { it.first }
        for ((view, label) in candidates) hideRow(view, label, false)
    }
    private fun findDrawer(screen: android.graphics.Rect, labels: List<TextView>): ViewGroup? {
        val known = labels.filter { policy.drawerLabel(it.text) in policy.protectedDrawer || policy.drawerLabel(it.text) in policy.drawer.values }
        if (!policy.confirmedDrawer(known.map { policy.drawerLabel(it.text) }.toSet())) return null
        return known.flatMap { ancestors(it) }.distinct().filter { group ->
            if (!group.isShown || !group.isAttachedToWindow) return@filter false
            val bounds = rect(group)
            if (bounds.width() < screen.width() * .30f || bounds.width() > screen.width() * .86f ||
                bounds.height() < screen.height() * .27f || bounds.left < screen.left + screen.width() * .12f ||
                kotlin.math.abs(bounds.right - screen.right) > screen.width() * .16f) return@filter false
            val inside = known.filter { isDescendant(it, group) }
            if (!policy.confirmedDrawer(inside.map { policy.drawerLabel(it.text) }.toSet())) return@filter false
            val points = inside.map(::rect)
            val density = group.resources.displayMetrics.density
            points.maxOf { it.left } - points.minOf { it.left } < 40*density &&
                points.maxOf { it.centerY() } - points.minOf { it.centerY() } > 75*density
        }.maxByOrNull { it.width.toLong() * it.height }
    }
    private fun drawerRow(label: TextView, panel: ViewGroup): View? {
        val density = label.resources.displayMetrics.density
        var best: View? = null
        for (group in ancestors(label)) {
            if (group === panel || !isDescendant(group, panel)) break
            val labels = collectText(group, 180, true).map { policy.drawerLabel(it.text) }
                .filter { it in policy.protectedDrawer || it in policy.drawer.values }.distinct()
            if (labels.size != 1 || group.height > 135*density) break
            if (group.width >= panel.width * .63f && group.height >= 32*density &&
                (group.isClickable || group.childCount > 1 || recycler(group.parent as? View))) best = group
        }
        return best
    }
    private fun cleanDrawer(screen: android.graphics.Rect, labels: List<TextView>) {
        if (drawerSelection.isEmpty()) return
        val panel = findDrawer(screen, labels) ?: return
        val inside = labels.filter { isDescendant(it, panel) }
        val known = inside.map { policy.drawerLabel(it.text) }.filter { it in policy.protectedDrawer || it in policy.drawer.values }
        val signature = known.distinct().sorted().joinToString(",")
        if (signature != lastDrawerSignature) {
            lastDrawerSignature = signature
            LogUtil.info("我的页面精简: 右侧菜单识别=" + signature + " panel=" + panel.javaClass.name)
        }
        for (label in inside.filter { policy.drawerLabel(it.text) in drawerSelection }) {
            val text = policy.drawerLabel(label.text)
            val row = drawerRow(label, panel)
            if (row != null) hideRow(row, text, true)
            else if (SystemClock.uptimeMillis() - lastDiagnosticAt > 3000L) {
                lastDiagnosticAt = SystemClock.uptimeMillis()
                LogUtil.warn("我的页面精简: 右侧菜单未确认整行 " + text + " parent=" + label.parent?.javaClass?.name)
            }
        }
    }

    private fun adLabel(text: String): Boolean {
        if (text.isBlank()) return false
        return text in setOf(
            "广告", "广告推广", "广告推荐", "赞助广告", "推广", "去看广告",
            "看广告", "观看广告", "看广告领金币", "看广告得奖励", "领红包广告",
            "广告福利", "广告奖励", "金宝箱", "看广告领福利"
        ) || (text.length <= 22 && (text.startsWith("看广告") ||
            text.startsWith("观看广告") || text.contains("广告领取")))
    }

    private fun adResource(view: View): Boolean {
        if (view.id == View.NO_ID) return false
        val name = try { view.resources.getResourceEntryName(view.id).lowercase() }
            catch (_: Throwable) { return false }
        val tokens = name.split('_')
        return tokens.any { it in setOf("ad", "ads", "advert", "advertisement", "sponsor") } ||
            (name.contains("ad_banner") || name.contains("ad_container") ||
             name.contains("advert_view") || name.contains("gold_box_pendant"))
    }

    private fun findAdCard(node: View, page: ViewGroup): View? {
        val density = node.resources.displayMetrics.density
        val screenWidth = node.resources.displayMetrics.widthPixels
        var current: View = node
        var best: View? = null
        repeat(9) {
            val parent = current.parent as? ViewGroup ?: return@repeat
            if (!isDescendant(parent, page) || parent === page) return best
            val w = parent.width
            val h = parent.height
            if (w >= screenWidth * .45f && h >= 32f * density &&
                h <= 280f * density && parent.isShown) {
                best = parent
                if (w >= screenWidth * .70f && h >= 48f * density) return parent
            }
            current = parent
        }
        return best
    }

    private fun hideMineAds(page: ViewGroup) {
        val now = SystemClock.uptimeMillis()
        if (now - lastAdScanAt < 700L) return
        lastAdScanAt = now
        val visibleText = collectVisibleText(page, 1300)
        var removed = 0
        val seen = HashSet<View>()
        for (label in visibleText) {
            if (!adLabel(normalized(label.text))) continue
            val candidate = findAdCard(label, page) ?: continue
            if (!seen.add(candidate)) continue
            // Keep account, settings, history and favourites untouched even if
            // a promotion sits near these controls.
            val protected = collectVisibleText(candidate, 120).any {
                normalized(it.text) in setOf("设置", "我的收藏", "观看历史", "历史",
                    "我的", "账号与隐私", "账号设置")
            }
            if (!protected) {
                hide(candidate, adStates, "我的页面广告卡片")
                removed++
            }
        }
        // Some native banners have no accessible text; only hide a subtree
        // when the app supplied an explicit *ad resource name*.
        val queue = java.util.ArrayDeque<View>()
        queue.addLast(page)
        var inspected = 0
        while (queue.isNotEmpty() && inspected++ < 1000) {
            val node = queue.removeFirst()
            if (node.visibility != View.VISIBLE) continue
            if (node !== page && adResource(node)) {
                val candidate = findAdCard(node, page) ?: node
                if (seen.add(candidate) && collectVisibleText(candidate, 120).none {
                    normalized(it.text) in setOf("设置", "我的收藏", "观看历史", "历史", "我的", "账号与隐私", "账号设置")
                }) {
                    hide(candidate, adStates, "原生广告容器")
                    removed++
                }
                continue
            }
            if (node is ViewGroup) for (i in 0 until node.childCount)
                queue.addLast(node.getChildAt(i))
        }
        if (removed > 0) LogUtil.incr("mineAdCardsHidden")
    }

    fun scan(activity: Activity?, roots: List<View>) {
        if (!active() || !isMain(activity) || activity == null) return
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return
        try {
            val decor = activity.window?.decorView ?: return
            if (!decor.isAttachedToWindow || !decor.isShown) return
            val valid = (listOf(decor) + roots).distinct().filter { it.isAttachedToWindow && it.isShown }
            // A focusable popup can own focus while the underlying Activity does not.
            if (!activity.hasWindowFocus() && valid.none { it.hasWindowFocus() }) return
            val screen = rect(decor)
            if (screen.width() <= 0 || screen.height() <= 0) return
            restoreRows { view, saved ->
                val texts = collectText(view, 180, true).map { if (saved.drawer) policy.drawerLabel(it.text) else normalized(it.text) }
                val known = if (saved.drawer) policy.drawer.values.toSet() + policy.protectedDrawer
                    else policy.shortcuts.values.toSet()
                val parentChanged = view.parent != null && view.parent !== saved.parentRef.get()
                parentChanged || saved.label !in texts || texts.any { it in known && it != saved.label }
            }
            // The host can set a previously verified row visible again. Keep
            // it hidden only while it still has the same label and parent.
            for ((view, saved) in rows.entries.map { it.key to it.value }) {
                if (!view.isAttachedToWindow || view.parent !== saved.parentRef.get() || view.visibility != View.VISIBLE) continue
                if (saved.label !in (if (saved.drawer) drawerSelection else shortcutSelection)) continue
                val lp = view.layoutParams
                if (saved.height != null && lp === saved.params && lp != null) {
                    lp.height = 0
                    if (lp is ViewGroup.MarginLayoutParams) { lp.topMargin = 0; lp.bottomMargin = 0 }
                    view.layoutParams = lp
                }
                ViewMutationRegistry.hide(view,"mine-row") { view.visibility=it }
                view.requestLayout()
            }
            val labels = collectVisibleText(decor)
            val now = SystemClock.uptimeMillis()
            if (now - lastScanEvidenceAt >= 12000L) {
                lastScanEvidenceAt = now
                val known = labels.map { normalized(it.text) }.filter { it in policy.shortcuts.values || it in policy.drawer.values || it in policy.protectedDrawer }.distinct()
                LogUtil.info("我的页面精简: View扫描 roots=${valid.size} known=$known nativeDrawer=${NativeMineMenu.drawerBound} nativeShortcuts=${NativeMineMenu.shortcutsBound}")
                if (shortcutSelection.isNotEmpty() && known.none { it in policy.shortcuts.values }) {
                    val queue = java.util.ArrayDeque<View>()
                    queue.add(decor)
                    val hosts = ArrayList<String>()
                    var count = 0
                    while (queue.isNotEmpty() && count++ < 1800 && hosts.size < 12) {
                        val node = queue.removeFirst()
                        if (!node.isShown) continue
                        if (node.javaClass.name.contains("compose", ignoreCase = true)) {
                            if (node.javaClass.name !in hosts) hosts.add(node.javaClass.name)
                        }
                        if (node is ViewGroup) for (i in 0 until node.childCount) queue.add(node.getChildAt(i))
                    }
                    LogUtil.info("我的页面精简: 快捷入口渲染宿主 compose=$hosts; 普通TextView未确认")
                }
            }
            if (shortcutSelection.isNotEmpty() || hideAds) cleanShortcuts(decor, labels)
            if (drawerSelection.isNotEmpty()) {
                for (root in valid) cleanDrawer(screen, if (root === decor) labels else collectVisibleText(root))
            }
            val page = minePage.get()
            if (hideAds && page != null && page.isShown && page.isAttachedToWindow) hideMineAds(page)
        } catch (e: Throwable) {
            LogUtil.warn("我的页面精简: 扫描失败 " + e.javaClass.simpleName + ": " + e.message)
        }
    }
    fun restoreAll() {
        restoreRows { _, _ -> true }
        restore(adStates)
        minePage.clear()
    }
}
