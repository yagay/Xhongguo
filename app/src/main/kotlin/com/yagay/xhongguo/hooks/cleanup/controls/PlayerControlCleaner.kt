package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.FeatureTrace
import com.yagay.xhongguo.FeatureTrace.Stage
import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.ImageView
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.PlayerControlPolicy.Item
import com.yagay.xhongguo.PlayerControlPolicy.Scope
import com.yagay.xhongguo.LogUtil
import java.util.WeakHashMap

/**
 * View-only cleanup. Do not alter host content models, gestures or player state.
 * Match native scopes before considering labels; never match by screen coordinates.
 * Resource names in 7.4.2.32 are mostly obfuscated, so unproven candidates fail open.
 */
internal object PlayerControlCleaner {
    private const val PUGC_INFO = "com.dragon.read.component.shortvideo.impl.infopanel.presenters.maininfo.pugc.PugcMainInfoView"
    private const val POST = "com.dragon.read.component.shortvideo.data.ugc.SaaSUgcPostData"
    private const val USER = "com.dragon.read.component.shortvideo.data.ugc.SaaSPostUserInfo"
    private const val RIGHT = "com.dragon.read.component.shortvideo.impl.rightview.ShortSeriesRightView"
    private const val HEADER = "com.dragon.read.component.shortvideo.impl.infoheader.ShortSeriesInfoHeaderView"
    private const val BOTTOM = "com.dragon.read.component.shortvideo.impl.infobottom.ShortSeriesInfoBottomView"
    private const val NAV = "com.dragon.read.widget.BottomTabFrameLayout"
    private const val SERIES_TITLE_BAR = "com.dragon.read.component.seriessdk.ui.titlebar.CommonTitleBar"
    private const val SERIES_SPEED_LAYOUT = "com.dragon.read.component.seriessdk.ui.titlebar.VideoSpeedLayout"
    private const val SPEED_ENTRY = "com.dragon.read.component.shortvideo.impl.catalogview.SpeedEntryTextView"
    private const val PUBLISH_DANMAKU = "com.dragon.read.component.shortvideo.danmaku.PublishDanmakuEntranceView"
    private const val HOT_COMMENT = "com.dragon.read.component.shortvideo.impl.infopanel.hotcomment.SeriesHotCommentView"
    private const val CATALOG = "com.dragon.read.component.shortvideo.impl.catalogview.KmpShortSeriesCatalogView"
    private const val INFO_PANEL = "com.dragon.read.component.shortvideo.impl.infopanel.ShortSeriesInfoPanelV2"
    private const val MAIN = "com.dragon.read.pages.main.MainFragmentActivity"
    private const val SERIES = "com.dragon.read.component.shortvideo.impl.ShortSeriesActivity"
    @Volatile private var selection = emptySet<PlayerControlPolicy.Option>()
    private data class Saved(val scope:Scope,val item: Item,val parent:java.lang.ref.WeakReference<View>,
        val root:java.lang.ref.WeakReference<View>,val text:String,val description:String,val nativeRole:Boolean) {
        val owner get()="player-control:"+PlayerControlPolicy.Option(scope,item).key
    }
    private val saved = WeakIdentityStore<View, Saved>()
    private val logged = mutableSetOf<String>()
    private var scanRevision=0L
    private var bindingRevision=0L
    fun nativeBindingChanged() { if(Looper.myLooper()==Looper.getMainLooper() && !ViewMutationRegistry.isMutating())bindingRevision++ }
    private fun capture(scope:Scope,item:Item,v:View)=Saved(scope,item,java.lang.ref.WeakReference(v.parent as? View),
        java.lang.ref.WeakReference(v.rootView),ownText(v),desc(v),stableNativeRole(v,item))
    private fun stableNativeRole(v:View,item:Item):Boolean {
        if(item in PlayerControlPolicy.rightItems) {
            val root=rightRegion(v) ?: return false
            return NativeRightControls.actionBindings(root).any { (anchor,role)->role==item && (anchor===v || inside(anchor,v)) } ||
                item in RightActionGroup.nativeRoles(v)
        }
        return when(item) {
            Item.DANMAKU->type(v,PUBLISH_DANMAKU)
            Item.HOT_COMMENT->type(v,HOT_COMMENT)
            Item.PROGRESS->NativeUiContract.isVideoSeekBar(v)
            Item.PAUSE_ICON->NativePauseIcon.matches(v)
            Item.AI_DECLARATION->aiDeclarationHost(v)!=null
            Item.ALBUM_ENTRY->NativePresentationRoles.catalog(v)==Item.ALBUM_ENTRY
            Item.SERIES_SELECTOR->NativePresentationRoles.catalog(v)==Item.SERIES_SELECTOR
            Item.SPEED_ENTRY->type(v,SPEED_ENTRY) || type(v,SERIES_SPEED_LAYOUT)
            Item.ACTORS->NativePresentationRoles.actor(v)
            Item.AUTHOR_NAME->NativePresentationRoles.authorRole(v)
            Item.FULL_SERIES,Item.WATCH_FULLSCREEN->NativePresentationRoles.entryRole(v)==item
            else->false
        }
    }
    private fun retained(v:View,s:Saved):Boolean =
        PlayerControlPolicy.Option(s.scope,s.item) in selection && v.isAttachedToWindow &&
            s.parent.get()!=null && v.parent===s.parent.get() && v.rootView===s.root.get() &&
            ViewMutationRegistry.owns(v,s.owner) && (if(s.nativeRole)stableNativeRole(v,s.item) else ownText(v)==s.text && desc(v)==s.description)
    fun configure(value: Set<PlayerControlPolicy.Option>) {
        val before=selection
        val next=value.toSet()
        selection=next
        if(before==next)return
        val apply=Runnable {
            if(selection!==next)return@Runnable
            ++scanRevision;++bindingRevision
            retire("selection-disabled") { _,old->PlayerControlPolicy.Option(old.scope,old.item) !in next }
            // Compound text edits share a baseline. Rebuild only if a text
            // option was actually changed, not for unrelated visibility flags.
            val textRoles=setOf(Item.ALBUM_NAME,Item.ALBUM_COUNT,Item.DESCRIPTION,Item.EPISODE)
            if((before-next+ (next-before)).any { it.item in textRoles })PlaybackTextCleanup.restoreAll()
            if(next.isEmpty()) { RightControlPacking.restoreAll();AuthorControlGroup.clear() }
        }
        if(Looper.myLooper()==Looper.getMainLooper())apply.run()
        else android.os.Handler(Looper.getMainLooper()).post(apply)
    }
    private fun retire(reason:String,filter:(View,Saved)->Boolean) {
        for((v,old) in saved.snapshot())if(saved[v]===old && filter(v,old)) {
            saved.remove(v);release(v,old,reason)
        }
    }
    // A transient no-match is not permission to unhide a proven widget.
    // Retire only detached/reparented views or disabled options.
    private fun deferScan(reason:String) {
        retire(reason) { v,old-> !retained(v,old) }
        FeatureTrace.route("player-control-scan",Stage.OBSERVED,"deferred: "+reason)
    }
    fun retireWindow(a:Activity) {
        if(Looper.myLooper()!=Looper.getMainLooper())return
        val root=a.window.peekDecorView() ?: return
        ++scanRevision;++bindingRevision
        retire("window-destroyed") { _,old->old.root.get()===root }
        PlaybackTextCleanup.restoreWithin(root)
        val rights=NativeRightControls.managedRoots().filter { inside(it,root) }
        if(rights.isNotEmpty())RightControlPacking.update(rights,emptySet(),scoped=true)
    }
    fun selected(scope:Scope,item:Item)=!ControlRevealController.revealed() && PlayerControlPolicy.Option(scope,item) in selection
    fun active(): Boolean = (!ControlRevealController.revealed() && selection.isNotEmpty()) || saved.isNotEmpty() || RightControlPacking.active() || PlaybackTextCleanup.active()
    private val earlyClasses=listOf(RIGHT,HEADER,BOTTOM,INFO_PANEL,PUGC_INFO,SERIES_TITLE_BAR,SPEED_ENTRY,
        HOT_COMMENT,CATALOG,NAV,PUBLISH_DANMAKU)
    /** Only schedule before drawing for a native component or owned region. */
    fun firstDrawCandidate(view:View):Boolean {
        if(ControlRevealController.revealed() || selection.isEmpty())return false
        if(saved.containsKey(view))return true
        if(exactEarlyRegion(view)!=null || NativePresentationRoles.entryRole(view)!=null || NativePresentationRoles.isNativeEntry(view))return true
        return NativeUiContract.isVideoSeekBar(view) || NativePauseIcon.matches(view)
    }
    private val regionTypes=object:LinkedHashMap<Class<*>,Boolean>(64,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Boolean>)=size>128
    }
    private fun nativeRegion(view:View):Boolean=NativeRightControls.isRoot(view) ||
        regionTypes.getOrPut(view.javaClass) { earlyClasses.any { it!=RIGHT && type(view,it) } }
    private fun exactEarlyRegion(view:View):View?=UiTraversalEngine.ancestor(view,14,::nativeRegion)
    fun rebindCandidate(root:View):Boolean=firstDrawCandidate(root) ||
        UiTraversalEngine.collect(root,64).any(::nativeRegion)
    fun hasOwnedViews()=saved.isNotEmpty() || PlaybackTextCleanup.active() || RightControlPacking.active()
    /** A rebind retires only this holder's old claims, not all visible rows. */
    fun beforeBind(root:View?) {
        if(root==null || !hasOwnedViews())return
        val prior=saved.snapshot().filter { (v,_)->inside(v,root) }
        if(prior.isNotEmpty()) {
            ++scanRevision;++bindingRevision
            for((v,old) in prior)if(saved[v]===old) {
                saved.remove(v);release(v,old,"holder-rebind")
            }
        }
        PlaybackTextCleanup.restoreWithin(root)
        if(RightControlPacking.active()) {
            val rights=NativeRightControls.managedRoots().filter { inside(it,root) }
            if(rights.isNotEmpty())RightControlPacking.update(rights,emptySet(),scoped=true)
        }
    }
    /** Cheap seed anchors, not descendants guessed from their labels. */
    fun firstDrawAnchor(view:View):Boolean=active() && !ControlRevealController.revealed() &&
        (nativeRegion(view) || NativeUiContract.isVideoSeekBar(view) || NativePauseIcon.matches(view) ||
            NativePresentationRoles.isNativeEntry(view))
    fun firstDrawRegion(view:View):View=rightRegion(view) ?: exactEarlyRegion(view) ?: view
    fun rightRegion(view:View):View?=exactAncestor(view,RIGHT)
    /** The setter fast path is deliberately restricted to dedicated native
     * classes. Compound controls still use the same region recognizer as scan. */
    fun claimFirstVisible(activity:Activity,view:View,stillCurrent:()->Boolean):Int? {
        if(ControlRevealController.revealed() || selection.isEmpty() || !stillCurrent() || !view.isAttachedToWindow ||
            view.rootView!==activity.window.peekDecorView())return null
        val scope=when(NativeBusinessResolver.knownPage(activity.javaClass)) {
            NativeBusinessResolver.Page.FEED->Scope.HOME
            NativeBusinessResolver.Page.SERIES->Scope.SERIES
            else->return null
        }
        val item=when {
            type(view,PUBLISH_DANMAKU)->Item.DANMAKU
            type(view,HOT_COMMENT)->Item.HOT_COMMENT
            NativeUiContract.isVideoSeekBar(view)->Item.PROGRESS
            NativePauseIcon.matches(view)->Item.PAUSE_ICON
            aiDeclarationHost(view)===view->Item.AI_DECLARATION
            NativePresentationRoles.entryRole(view)!=null->NativePresentationRoles.entryRole(view) ?: return null
            NativePresentationRoles.authorRole(view)->Item.AUTHOR_NAME
            else->NativePresentationRoles.catalog(view)?.takeIf { it!=Item.SERIES_SELECTOR || scope==Scope.SERIES } ?: return null
        }
        if(PlayerControlPolicy.Option(scope,item) !in selection || !stillCurrent())return null
        val next=capture(scope,item,view)
        val old=saved.put(view,next)
        ViewMutationRegistry.claim(view,next.owner,View.GONE,View.VISIBLE)
        if(old!=null && old.owner!=next.owner)release(view,old,"role-changed")
        FeatureTrace.featureBatched(PlayerControlPolicy.Option(scope,item).key,Stage.MATCHED,"first-visible native role")
        return ViewMutationRegistry.hostVisibility(view,View.VISIBLE)
    }
    private fun type(v: View, name: String) = if(name==RIGHT)NativeRightControls.isRoot(v) else NativeMetadataAccess.extendsType(v.javaClass, name)
    // Exact APK-backed accessors; never target generic image or text siblings.
    private fun titleBarChild(bar: View, getter: String, resultType: String): View? = runCatching {
        val method = ContractResolver.method(bar.javaClass,getter,resultType) ?: return@runCatching null
        val child = method.invoke(bar) as? View ?: return@runCatching null
        child.takeIf { it !== bar && inside(it, bar) }
    }.getOrNull()
    private fun ownText(v:View):String=UiTraversalEngine.nodeLabels(v).text
    private fun desc(v:View):String=UiTraversalEngine.nodeLabels(v).description
    private fun entry(v:View):String=ResourceNameIndex.entry(v)
    private fun resourceRole(v:View,vararg names:String):Boolean=entry(v) in names
    private fun matches(v: View, vararg labels: String): Boolean =
        ownText(v) in labels || desc(v) in labels
    private fun children(root:View):List<View> = UiTraversalEngine.collect(root)
    private fun inside(v:View,root:View)=UiTraversalEngine.contains(root,v)
    private fun exactAncestor(v:View,name:String)=UiTraversalEngine.ancestor(v) { type(it,name) }
    private fun nativeText(owner: View, model: String, member: String): String =
        runCatching {
            val modelType=Class.forName(model,false,owner.javaClass.classLoader)
            val obj=NativePresentationRoles.model(owner,modelType) ?: return@runCatching ""
            val value = obj.javaClass.getDeclaredField(member).apply { isAccessible = true }
            if (value.type != String::class.java) "" else (value.get(obj) as? String).orEmpty().trim()
        }.getOrDefault("")
    fun recordVisibility(v:View,requested:Int,actual:Int) {
        if(requested!=View.VISIBLE || actual!=View.GONE || v.visibility!=View.GONE)return
        val old=saved[v] ?: return
        if(ViewMutationRegistry.owns(v,old.owner))FeatureTrace.featureBatched(PlayerControlPolicy.Option(old.scope,old.item).key,Stage.APPLIED,"native visibility rebind constrained")
    }
    private fun setVisibility(v: View, value: Int) {
        if (v.visibility == value) return
        v.visibility=value
    }
    fun restore(reason:String="explicit-restore") {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        ++scanRevision;++bindingRevision
        RightControlPacking.restoreAll()
        AuthorControlGroup.clear()
        PlaybackTextCleanup.restoreAll()
        val revision=scanRevision
        val previous=saved.snapshot()
        for((v,old) in previous) {
            if(revision!=scanRevision)return
            if(saved[v]!==old)continue
            runCatching { release(v,old,reason) }.onSuccess {
                if (saved[v] === old) saved.remove(v)
            }.onFailure { error ->
                LogUtil.warn("控件恢复失败 reason=$reason view=${v.javaClass.name} error=${error.javaClass.simpleName}: ${error.message}")
            }
        }
    }
    private fun release(v:View,old:Saved,reason:String) {
        val desired=ViewMutationRegistry.desired(v)
        val restored=ViewMutationRegistry.release(v,old.owner) { state -> setVisibility(v,state) }
        if(restored && !ViewMutationRegistry.owns(v) && desired==v.visibility)
            FeatureTrace.feature(PlayerControlPolicy.Option(old.scope,old.item).key,Stage.RESTORED,reason+" "+v.javaClass.name)
    }
    /** Strict native statement layout; class names and child roles survive
     * resource ID obfuscation. No coordinate or global icon matching. */
    private fun aiDeclarationHost(v: View): View? {
        if(!type(v,BOTTOM))return null
        if(NativePresentationRoles.statement(v))return v
        if(v !is android.widget.FrameLayout || v.childCount!=1)return null
        val row=v.getChildAt(0) as? ViewGroup ?: return null
        if(row.javaClass.name!="androidx.constraintlayout.widget.ConstraintLayout" || row.childCount!=2)return null
        val parts=(0 until row.childCount).map { row.getChildAt(it) }
        val icon=parts.filterIsInstance<ImageView>().singleOrNull() ?: return null
        val label=parts.filterIsInstance<TextView>().singleOrNull() ?: return null
        val nativeIcon=type(icon,"com.dragon.read.component.shortvideo.api.scale.ShortSeriesScaleImageView")
        val nativeLabel=type(label,"com.dragon.read.component.shortvideo.api.scale.ShortSeriesScaleTextView")
        // The verified dedicated native host also supports remotely configured
        // statement text and recycled/temporarily blank labels.
        if(nativeIcon && nativeLabel)return v
        // Older compatible layouts must have the same isolated shape and
        // exact statement text before the entire container can be hidden.
        return null
    }
    private fun clickableSlot(v: View, boundary: View): View {
        var p = v
        while (p !== boundary) {
            if (p.isClickable && p !is TextView) return p
            val next = p.parent as? View ?: break
            if (next === boundary) break
            p = next
        }
        return v
    }
    private fun uniqueLabel(root: View, labels: Set<String>): View? =
        children(root).filter { ownText(it) in labels || desc(it) in labels }.singleOrNull()
    private fun scopedTabs(nodes: List<View>, labels: Set<String>): View? {
        val hits = nodes.filter { ownText(it) in labels &&
            (it.isShown || saved.containsKey(it)) && exactAncestor(it,HEADER)==null && exactAncestor(it,BOTTOM)==null && exactAncestor(it,RIGHT)==null }
        if (hits.map(::ownText).distinct().size < 3) return null
        // Find the smallest ancestor containing the distinct tab labels;
        // refuse a full decor/root match or a container holding playback overlays.
        var p = hits.first().parent as? View
        while (p is ViewGroup && p.parent is View) {
            val subtree = children(p)
            if (subtree.any { type(it, RIGHT) || type(it, HEADER) }) return null
            if (subtree.map(::ownText).toSet().intersect(labels).size >= 3) return p
            p = p.parent as? View
        }
        return null
    }
    private val rightItems=PlayerControlPolicy.rightItems
    private val infoItems=setOf(Item.AUTHOR_NAME,Item.TITLE,Item.DESCRIPTION,Item.EPISODE,Item.PREMIERE,Item.EXPAND,Item.ACTORS,Item.TAGS)
    private val albumChildItems=setOf(Item.ALBUM_ICON,Item.ALBUM_ARROW,Item.ALBUM_NAME,Item.ALBUM_COUNT)
    private val catalogueItems=albumChildItems+setOf(Item.ALBUM_ENTRY,Item.SERIES_SELECTOR,Item.SERIES_SELECTOR_ARROW)
    private val directItems=setOf(Item.PROGRESS,Item.CLEAR_SCREEN_ENTRY,Item.DANMAKU,Item.PAUSE_ICON)
    private fun collectRight(right:View,chosen:Set<Item>,traversal:UiTraversalEngine,add:(View?,Item)->Unit) {
        if(chosen.none { it in rightItems })return
        val snapshot=RightControlSnapshot(right,traversal.children(right),traversal)
        for((slot,role) in RightActionGroup.resolve(snapshot,chosen,traversal))add(slot,role)
    }
    /** A partial pass is legal only for exact native right roots inside the
     * current confirmed player page. No sweep of claims on other regions. */
    fun scanRight(activity:Activity?,dirty:List<View>,stillCurrent:()->Boolean={true},early:Boolean=false,legacyOwns:(View)->Boolean):Boolean {
        if(ControlRevealController.revealed() || activity==null || dirty.isEmpty() || Looper.myLooper()!=Looper.getMainLooper())return false
        val environment=PageEnvironment.capture(activity)
        if(!early && (!environment.focused || environment.engine==null))return false
        val scope=when(if(early)NativeBusinessResolver.knownPage(activity.javaClass) else environment.page) {
            NativeBusinessResolver.Page.FEED->Scope.HOME
            NativeBusinessResolver.Page.SERIES->Scope.SERIES
            else->return false
        }
        val selected=selection
        val chosen=selected.filter { it.scope==scope && it.item in rightItems }.map { it.item }.toSet()
        val rights=linkedSetOf<View>()
        for(node in dirty) {
            val right=exactAncestor(node,RIGHT) ?: return false
            if(!right.isAttachedToWindow || !right.isShown || !inside(right,activity.window.decorView))return false
            if(early && UiTraversalEngine.collect(right,FirstDrawPolicy.MAX_REGION_NODES+1).size>FirstDrawPolicy.MAX_REGION_NODES)return false
            rights.add(right)
        }
        val revision=++scanRevision
        val decor=activity.window.decorView
        val playback=NativePlaybackSession.generation()
        fun valid()=stillCurrent() && playback==NativePlaybackSession.generation() && revision==scanRevision && selected===selection && activity.window.decorView===decor &&
            !activity.isDestroyed && !activity.isFinishing && (early || activity.hasWindowFocus())
        return UiTraversalEngine.scoped { index->
            val targets=linkedMapOf<View,Item>()
            fun add(v:View?,item:Item) { if(v!=null && item in chosen && v.isAttachedToWindow)targets.putIfAbsent(v,item) }
            for(right in rights)collectRight(right,chosen,index,::add)
            if(!valid())return@scoped false
            reconcileControls(scope,targets,rights.toList(),legacyOwns,scoped=true,valid=::valid)
            valid()
        }
    }
    fun scan(activity: Activity?, allowed: Boolean, progress: (View) -> Boolean, fullSeries: (View) -> Boolean,
             bottomMask: (View) -> Boolean, legacyOwns: (View) -> Boolean = { false },stillCurrent:()->Boolean={true},
              early:Boolean=false,earlyRoots:List<View> = emptyList()) {
        for(step in scanSteps(activity,allowed,progress,fullSeries,bottomMask,legacyOwns,stillCurrent,early,earlyRoots))Unit
    }

    fun scanSteps(activity: Activity?, allowed: Boolean, progress: (View) -> Boolean, fullSeries: (View) -> Boolean,
             bottomMask: (View) -> Boolean, legacyOwns: (View) -> Boolean = { false },stillCurrent:()->Boolean={true},
              early:Boolean=false,earlyRoots:List<View> = emptyList()):Sequence<Unit> = sequence {
        if (Looper.myLooper() != Looper.getMainLooper() || !stillCurrent()) return@sequence
        val page=if(early)NativeBusinessResolver.knownPage(activity?.javaClass) else PageEnvironment.capture(activity).page
        val scope=when(page) {
            NativeBusinessResolver.Page.FEED->Scope.HOME
            NativeBusinessResolver.Page.SERIES->Scope.SERIES
            else->if(NativeBusinessResolver.isAlbumDetail(activity?.javaClass))Scope.SERIES else null
        }
        val selected=selection
        val chosen = selected.filter { it.scope == scope }.map { it.item }.toSet()
        if(ControlRevealController.revealed() || !allowed || selected.isEmpty()) {
            if(!early)restore(if(ControlRevealController.revealed())"temporary-reveal" else "disabled-or-paused")
            return@sequence
        }
        if(scope==null || chosen.isEmpty() || activity==null || activity.isDestroyed || activity.isFinishing) {
            if(!early)deferScan("no-confirmed-page")
            return@sequence
        }
        val decor = activity.window.decorView
        val revision=++scanRevision
        val binding=bindingRevision
        val playback=NativePlaybackSession.generation()
        fun valid()=stillCurrent() && playback==NativePlaybackSession.generation() &&
            (if(early)revision==scanRevision else binding==bindingRevision) && selected===selection && activity.window.decorView===decor &&
            !activity.isDestroyed && !activity.isFinishing
        fun children(root:View)=UiTraversalEngine.collect(root)
        val pageNodes=ArrayList<View>()
        if(!early) {
            val queue=java.util.ArrayDeque<View>()
            queue.add(decor)
            while(queue.isNotEmpty() && pageNodes.size<6000) {
                if(!valid())return@sequence
                val node=queue.removeFirst()
                if(node!==decor && (!node.isAttachedToWindow || node.rootView!==decor))continue
                pageNodes.add(node)
                if(node is ViewGroup)for(i in 0 until node.childCount) {
                    if(pageNodes.size+queue.size>=6000)break
                    node.getChildAt(i)?.let(queue::addLast)
                }
                if(pageNodes.size%16==0)yield(Unit)
            }
        }
        val partial=early
        val regions=if(partial)earlyRoots.mapNotNull { exactEarlyRegion(it) ?: it.takeIf(::firstDrawAnchor) }.distinct().filter {
            it.isAttachedToWindow && inside(it,decor) && UiTraversalEngine.collect(it,FirstDrawPolicy.MAX_REGION_NODES+1).size<=FirstDrawPolicy.MAX_REGION_NODES
        }.take(4) else emptyList()
        if(partial && regions.isEmpty())return@sequence
        val nodes=if(partial)regions.flatMap { children(it) }.distinct() else pageNodes
        val infoChosen=chosen.any { it in infoItems }
        val catalogueChosen=chosen.any { it in catalogueItems }
        val entryChosen=Item.FULL_SERIES in chosen || Item.WATCH_FULLSCREEN in chosen
        val shadeChosen=Item.TOP_MASK in chosen || Item.BOTTOM_MASK in chosen
        val catalogs=ArrayList<Pair<View,Item>>()
        val rights=ArrayList<View>();val headers=ArrayList<View>();val pugc=ArrayList<View>()
        val infoPanels=ArrayList<View>();val seriesTitleBars=ArrayList<View>();val speedEntries=ArrayList<View>()
        for(node in nodes) {
            if(!valid())return@sequence
            if(!node.isAttachedToWindow || node.rootView!==decor)continue
            if(type(node,RIGHT))rights.add(node)
            if(type(node,HEADER))headers.add(node)
            if(type(node,PUGC_INFO))pugc.add(node)
            if(type(node,INFO_PANEL))infoPanels.add(node)
            if(scope==Scope.SERIES && type(node,SERIES_TITLE_BAR))seriesTitleBars.add(node)
            if(type(node,SPEED_ENTRY))speedEntries.add(node)
            if(type(node,CATALOG))NativePresentationRoles.catalog(node)?.let { catalogs.add(node to it) }
            yield(Unit)
        }
        // AlbumDetailActivity also has non-player detail content; require a
        // native playback surface before using series settings there.
        if(NativeBusinessResolver.isAlbumDetail(activity.javaClass) &&
            (if(early)NativePlaybackSession.currentFor(activity)==null
             else rights.none { it.isShown } || nodes.none { progress(it) && it.isShown })) { if(!early)deferScan("album-player-not-ready");return@sequence }
        // MainFragmentActivity also hosts other tabs; no video controls means
        // no safe identification of a visible feed.
        if (!early && rights.none { it.isShown } && headers.none { it.isShown } && infoPanels.none { it.isShown } &&
            speedEntries.none { it.isShown || saved.containsKey(it) || saved.containsKey(it.parent as? View) } &&
            seriesTitleBars.none { it.isShown } && pugc.none { it.isShown } && catalogs.isEmpty()) { if(!early)deferScan("native-regions-not-ready"); return@sequence }
        val targets = LinkedHashMap<View, Item>()
        val targetParents=java.util.IdentityHashMap<View,View?>()
        if(!early)for(item in chosen)FeatureTrace.featureBatched(PlayerControlPolicy.Option(scope,item).key,Stage.TRIGGERED,"visible playback scan")
        val textTargets=linkedMapOf<TextView,List<IntRange>>()
        val textBaselines=java.util.IdentityHashMap<TextView,String>()
        fun add(v: View?, item: Item) {
            if(v!=null && item in chosen && v.isAttachedToWindow && v.rootView===decor && !targets.containsKey(v)) {
                targets[v]=item;targetParents[v]=v.parent as? View
            }
        }
        for (bar in seriesTitleBars) {
            // ShortSeriesSingleFragment uses this SDK title bar through gs4.b:
            // left/right click listeners and title text are independent APIs.
            if(Item.SERIES_BACK in chosen)add(titleBarChild(bar, "getLeftIcon", "android.widget.ImageView"), Item.SERIES_BACK)
            if(Item.SERIES_MORE in chosen)add(titleBarChild(bar, "getRightIcon", "android.widget.ImageView"), Item.SERIES_MORE)
            val episodeText = if(Item.SERIES_EPISODE in chosen)titleBarChild(bar, "getTitleText", "android.widget.TextView") else null
            // Only the dedicated title-bar text is eligible, never video info or
            // the episode selector. Allow recycled blank text to become a number.
            add(episodeText, Item.SERIES_EPISODE)
            // Separate native SDK speed implementation, not the clean-screen bar.
            if(Item.SPEED_ENTRY in chosen)add(titleBarChild(bar, "getVideoSpeedLayout", SERIES_SPEED_LAYOUT), Item.SPEED_ENTRY)
            yield(Unit)
            if(!valid())return@sequence
        }
        for (speed in speedEntries) {
            // Only collapse a dedicated single-child FrameLayout wrapper, never
            // the entire action bar or a container with other controls.
            add(speed, Item.SPEED_ENTRY)
        }
        // The right-side author group is independent of the bottom author
        // name and PUGC info panel. Do not hide their follow entry globally.
        if(Item.AUTHOR_NAME in chosen)for(author in pugc)add(NativePresentationRoles.authorName(author),Item.AUTHOR_NAME)
        if(chosen.any { it in rightItems })for(right in rights) {
            if(!valid())return@sequence
            val started=android.os.SystemClock.uptimeMillis()
            collectRight(right,chosen,UiTraversalEngine.current() ?: UiTraversalEngine(),::add)
            UiWorkBudget.record("control-role-right",started)
            yield(Unit)
        }
        if(infoChosen)for (header in (headers+infoPanels).distinct()) {
            val regions=NativePresentationRoles.infoRegions(header)
            val sub = regions.flatMap { children(it) }.distinct()
            val post=if(Item.AUTHOR_NAME in chosen || Item.DESCRIPTION in chosen || Item.EPISODE in chosen)runCatching {
                val t=Class.forName(POST,false,header.javaClass.classLoader)
                ContractResolver.typedField(header.javaClass,t)?.get(header)
            }.getOrNull() else null
            val userName=if(Item.AUTHOR_NAME in chosen)runCatching {
                val user=post?.javaClass?.getField("userInfo")?.get(post) ?: return@runCatching null
                user.javaClass.getField("userName").get(user) as? String
            }.getOrNull()?.trim().orEmpty() else ""
            for (v in sub) {
                if(!valid())return@sequence
                yield(Unit)
                if(!valid())return@sequence
                if(!v.isAttachedToWindow || v.rootView!==decor || !inside(v,header))continue
                if(NativePresentationRoles.actor(v)) { add(v,Item.ACTORS);continue }
                val text = if(post!=null && v is TextView)ownText(v) else ""
                if(post!=null && v is TextView) {
                    if(resourceRole(v,"author_name","user_name","nickname") && userName.isNotBlank() && text in setOf(userName,"@$userName"))add(v,Item.AUTHOR_NAME)
                    // The compound episode/title text belongs to the UGC header.
                    // Keep spans and let existing DESCRIPTION/EPISODE settings control it.
                    if(resourceRole(v,"video_desc","series_intro","episode_intro") && AlbumControlText.episode(text)!=null) {
                        val source=PlaybackTextCleanup.original(v).toString()
                        val ranges=AlbumControlText.episodeRemoval(source,chosen)
                        if(ranges.isNotEmpty()) {
                            if(ranges.single()==source.indices) {
                                add(v,Item.DESCRIPTION)
                            } else { textTargets[v]=ranges;textBaselines[v]=source }
                        }
                    }
                }
                if (resourceRole(v,"premiere","premiere_tag","first_publish_tag")) add(v, Item.PREMIERE)
                if (v is TextView && resourceRole(v,"series_title","episode_title")) add(v, Item.TITLE)
                if (v is TextView && resourceRole(v,"series_intro","video_desc","episode_intro")) add(v, Item.DESCRIPTION)
                if (v is TextView && resourceRole(v,"episode_number","episode_index","episode_count")) add(v, Item.EPISODE)
                if (resourceRole(v,"expand_button","collapse_button","expand_intro") && exactAncestor(v,HOT_COMMENT)==null) add(v, Item.EXPAND)
                // Actor visibility is based on the native celebrity layout, not an actor-shaped title.
                if (Item.TAGS in chosen && (type(v,"com.dragon.read.component.shortvideo.api.scale.specialview.ShortSeriesScaleTagLayout") ||
                    type(v,"com.dragon.read.component.shortvideo.impl.seriesdetail.SeriesWithAppScaleTagLayout"))) {
                    // Do not hide an actor together with unrelated tags.
                    // The native tag layout owns these labels. Actor layouts are separate.
                    val tags=children(v).filterIsInstance<TextView>().filter { tag->
                        UiTraversalEngine.ancestor(tag,8,NativePresentationRoles::actor)==null
                    }
                    for(tag in tags)add(tag,Item.TAGS)
                }
            }
        }
        // 74767 classes18.dex: ShortSeriesInfoBottomView.b registers only
        // PlayerBaseInfoComponentId.Statement. Its constructor inflates
        // cw2.xml (0x7f05147e): exactly one ConstraintLayout containing
        // ShortSeriesScaleImageView (warning icon) + ShortSeriesScaleTextView.
        // Hide the dedicated native host, not the label or an arbitrary icon.
        if(Item.AI_DECLARATION in chosen) {
            val declarationHosts=nodes.filter { type(it,BOTTOM) }
            for(bottom in declarationHosts) { if(!valid())return@sequence;add(aiDeclarationHost(bottom),Item.AI_DECLARATION);yield(Unit) }
            // No label-only fallback: a label cannot prove ownership of its icon/slot.
        }
        if(Item.HOT_COMMENT in chosen || Item.HOT_COMMENT_EXPAND in chosen)for(hot in nodes.filter { type(it,HOT_COMMENT) }) {
            add(hot,Item.HOT_COMMENT)
            if(Item.HOT_COMMENT_EXPAND in chosen)children(hot).filter { resourceRole(it,"hot_comment_expand","comment_expand_button") }.singleOrNull()?.let { add(it,Item.HOT_COMMENT_EXPAND) }
        }
        // Native Compose catalogue exposes an actual bound album/series model; no text/layout guessing.
        if(catalogueChosen)for((v,role) in catalogs) {
            if(role!=Item.SERIES_SELECTOR || scope==Scope.SERIES)add(v,role)
        }
        // Native Compose renderer owns fused detail text. Legacy children are
        // independently selectable only when a semantic resource identifies them.
        if(catalogueChosen)for((catalog,role) in catalogs) {
            yield(Unit)
            if(!valid())return@sequence
            if(role==Item.ALBUM_ENTRY && chosen.none { it in albumChildItems } || role==Item.SERIES_SELECTOR && Item.SERIES_SELECTOR_ARROW !in chosen)continue
            val sub=children(catalog).filter { it!==catalog && !progress(it) }
            if(role==Item.ALBUM_ENTRY) {
                for((item,resources) in listOf(Item.ALBUM_ICON to setOf("album_icon","catalog_icon"),
                    Item.ALBUM_ARROW to setOf("album_arrow","catalog_arrow"),
                    Item.ALBUM_NAME to setOf("album_title","album_name"),
                    Item.ALBUM_COUNT to setOf("album_count","album_episode_count"))) {
                    if(item in chosen)add(sub.filter { ResourceNameIndex.entry(it) in resources && children(it).none(progress) }.singleOrNull(),item)
                }
            } else if(scope==Scope.SERIES) {
                add(sub.filter { resourceRole(it,"episode_selector_arrow","catalog_arrow") }.singleOrNull(),Item.SERIES_SELECTOR_ARROW)
            }
        }
        // Named native clean-screen accessors survive obfuscation of the
        // catalog toolbar owner. Invoke only within that exact namespace.
        if(Item.CLEAR_SCREEN_ENTRY in chosen)for(v in nodes) {
            if(!valid())return@sequence
            yield(Unit)
            if(!v.javaClass.name.startsWith("com.dragon.read.component.shortvideo.impl.catalogview."))continue
            for(getter in listOf("getCleanScreenEnterIconView","getCleanScreenExitIconView")) {
                val icon=runCatching { ContractResolver.method(v.javaClass,getter,"android.view.View")?.invoke(v) as? View }.getOrNull()
                if(icon!=null && icon!==v && inside(icon,v))add(clickableSlot(icon,v),Item.CLEAR_SCREEN_ENTRY)
            }
        }
        val nativeEntries=ArrayList<NativePresentationRoles.EntryButtons>()
        if(entryChosen)for(v in nodes) {
            if(!valid())return@sequence
            NativePresentationRoles.entryButtons(v)?.let(nativeEntries::add)
            yield(Unit)
        }
        for(entry in nativeEntries) {
            add(entry.episode,Item.FULL_SERIES)
            add(entry.fullscreen,Item.WATCH_FULLSCREEN)
        }
        if(entryChosen || shadeChosen || chosen.any { it in directItems })for (v in nodes) {
            if(!valid())return@sequence
            yield(Unit)
            if(!valid())return@sequence
            if(!v.isAttachedToWindow || v.rootView!==decor)continue
            if(shadeChosen)for((shade,role) in NativePresentationRoles.shadeRoles(v))add(shade,role)
            if (Item.FULL_SERIES in chosen && fullSeries(v) && nativeEntries.none { inside(it.episode,v) || inside(it.fullscreen,v) }) add(v, Item.FULL_SERIES)
            if (Item.PROGRESS in chosen && progress(v)) add(v, Item.PROGRESS)
            // No text-only fullscreen fallback: native entry roles above are authoritative.
            if(Item.CLEAR_SCREEN_ENTRY in chosen && resourceRole(v,"clean_screen_enter","clean_screen_exit","clean_screen_button") && exactAncestor(v,CATALOG)!=null && v.isClickable) add(v,Item.CLEAR_SCREEN_ENTRY)
            if (Item.BOTTOM_MASK in chosen && bottomMask(v)) add(v, Item.BOTTOM_MASK)
            // Strict semantic markers only. No generic ImageView/gradient matching.
            // Native publish entry is an image-based custom View; it has no reliable label.
            // Hide the entire entry, not its icon or the separate danmaku renderer/switch.
            if (Item.DANMAKU in chosen && type(v, PUBLISH_DANMAKU)) add(v, Item.DANMAKU)
            if(Item.PAUSE_ICON in chosen && NativePauseIcon.matches(v))add(v,Item.PAUSE_ICON)
            if (Item.TOP_MASK in chosen && resourceRole(v,"top_gradient_mask","player_top_mask") && exactEarlyRegion(v)!=null) add(v,Item.TOP_MASK)
            if (Item.BOTTOM_MASK in chosen && resourceRole(v,"bottom_gradient_mask","player_bottom_mask") && exactEarlyRegion(v)!=null) add(v,Item.BOTTOM_MASK)
        }
        // Native bottom navigation has independent per-tab ownership.
        // Legacy native group rules retain ownership of captured views; independent rules still handle the rest.
        // Visibility claims coexist; a legacy-owned hidden View can also have
        // an independent rule. Special non-registry native owners stay excluded.
        if(!valid())return@sequence
        targets.keys.removeAll { !it.isAttachedToWindow || it.rootView!==decor || targetParents[it]!==it.parent }
        textTargets.keys.removeAll { !it.isAttachedToWindow || it.rootView!==decor || textBaselines[it]!=PlaybackTextCleanup.original(it).toString() }
        excludeSpecialOwners(targets,legacyOwns)
        textTargets.keys.filter { legacyOwns(it) || targets.keys.any { target->inside(it,target) } }.toList().forEach { textTargets.remove(it) }
        if(!valid())return@sequence
        if(partial)PlaybackTextCleanup.retainWithin(textTargets.keys,regions)
        else PlaybackTextCleanup.retainWithin(textTargets.keys,listOf(decor))
        for((view,ranges) in textTargets) {
            yield(Unit)
            if(!view.isAttachedToWindow || view.rootView!==decor || textBaselines[view]!=PlaybackTextCleanup.original(view).toString())continue
            if(!valid())return@sequence
            val before=PlaybackTextCleanup.original(view).toString()
            PlaybackTextCleanup.apply(view,ranges)
            if(view.text.toString()!=before) {
                val roles=if(AlbumControlText.hasCombined(before))setOf(Item.ALBUM_NAME,Item.ALBUM_COUNT) else setOf(Item.DESCRIPTION,Item.EPISODE)
                for(item in roles.intersect(chosen))FeatureTrace.feature(PlayerControlPolicy.Option(scope,item).key,Stage.APPLIED,view.javaClass.name+" compound text")
            }
        }
        val textRoles=textTargets.keys.flatMap { view ->
            if(AlbumControlText.hasCombined(PlaybackTextCleanup.original(view).toString()))listOf(Item.ALBUM_NAME,Item.ALBUM_COUNT)
            else listOf(Item.DESCRIPTION,Item.EPISODE)
        }.toSet()
        if(!early)for(item in chosen)if(item !in targets.values && item !in textRoles &&
            saved.snapshot().none { (v,s)->s.scope==scope && s.item==item && retained(v,s) && inside(v,decor) })
            FeatureTrace.featureBatched(PlayerControlPolicy.Option(scope,item).key,Stage.MISSING,"no independent target on this scan")
        if(valid()) {
            if(partial) {
                yieldAll(reconcileVisibilitySteps(scope,targets,::valid,{ v->v.rootView===decor && targetParents[v]===v.parent }) { v->regions.any { inside(v,it) } })
                if(valid() && rights.isNotEmpty())RightControlPacking.update(rights,ownedRightTargets(rights),scoped=true)
            } else {
                yieldAll(reconcileVisibilitySteps(scope,targets,::valid,{ v->v.rootView===decor && targetParents[v]===v.parent }))
                if(valid())RightControlPacking.update(rights,ownedRightTargets(rights),scoped=true)
            }
        }
    }
    /** Pause reveal must use the same verified catalogue role as cleanup. */
    fun pauseEpisodeSelector(owner:Activity):View? {
        val engine=NativePlaybackSession.currentFor(owner)
        if(NativeBusinessResolver.page(owner,engine)!=NativeBusinessResolver.Page.SERIES)return null
        val decor=owner.window.decorView
        val traversal=UiTraversalEngine.current() ?: UiTraversalEngine()
        val album=NativeEpisodeQueue.read(owner,engine)?.let { it.item.group.kind==NativeEpisodeQueue.Kind.ALBUM }
        return traversal.children(decor).filter { view->
            val role=NativePresentationRoles.catalog(view)
            (role==Item.ALBUM_ENTRY && album!=false || role==Item.SERIES_SELECTOR && album!=true) &&
                traversal.children(view).none(NativeUiContract::isVideoSeekBar)
        }.singleOrNull()
    }
    private fun excludeSpecialOwners(targets:MutableMap<View,Item>,legacyOwns:(View)->Boolean) {
        targets.keys.removeAll { legacyOwns(it) && !ViewMutationRegistry.owns(it) }
    }
    private fun reconcileControls(scope:Scope,targets:MutableMap<View,Item>,rights:List<View>,
                                  legacyOwns:(View)->Boolean,scoped:Boolean,valid:()->Boolean) {
        if(!valid())return
        if(scoped)excludeSpecialOwners(targets,legacyOwns)
        reconcileVisibility(scope,targets,valid) { v->!scoped || rights.any { inside(v,it) } }
        if(!valid())return
        RightControlPacking.update(rights,ownedRightTargets(rights),scoped=true)
    }
    private fun ownedRightTargets(rights:List<View>)=saved.snapshot().filter { (v,s)->
        s.item in rightItems && retained(v,s) && rights.any { inside(v,it) }
    }.map { it.first }.toSet()
    private fun reconcileVisibility(scope:Scope,targets:Map<View,Item>,valid:()->Boolean,affected:(View)->Boolean={true}) {
        for(step in reconcileVisibilitySteps(scope,targets,valid,affected=affected))Unit
    }
    private fun reconcileVisibilitySteps(scope:Scope,targets:Map<View,Item>,valid:()->Boolean,
        targetValid:(View)->Boolean={true},affected:(View)->Boolean={true}):Sequence<Unit> = sequence {
        val currentRoots=targets.keys.map { it.rootView }.toSet()
        val stale = saved.keys().filter { v-> affected(v) && targets.keys.none { it===v } &&
            saved[v]?.let { !retained(v,it) || (v.rootView in currentRoots && it.scope!=scope) }==true }
        for (v in stale) {
            if(!valid())return@sequence
            val old = saved.remove(v) ?: continue
            release(v,old,"target-invalidated")
            yield(Unit)
        }
        for ((v,item) in targets) {
            if(!valid())return@sequence
            if(!v.isAttachedToWindow || v.rootView !in currentRoots || !targetValid(v))continue
            val previous=saved[v]
            if(previous!=null && previous.scope==scope && previous.item==item &&
                previous.parent.get()===v.parent && previous.root.get()===v.rootView &&
                v.visibility==View.GONE && ViewMutationRegistry.owns(v,previous.owner) &&
                (previous.nativeRole || ownText(v)==previous.text && desc(v)==previous.description)) {
                yield(Unit);continue
            }
            val featureId=PlayerControlPolicy.Option(scope,item).key
            val shape=v.javaClass.name+" id="+entry(v)+" parent="+(v.parent as? View)?.javaClass?.name
            FeatureTrace.featureBatched(featureId,Stage.MATCHED,shape)
            if(v.visibility==View.VISIBLE || ViewMutationRegistry.owns(v) || item==Item.AUTHOR_CARD || stableNativeRole(v,item)) {
                val next=capture(scope,item,v)
                val old=saved.put(v,next)
                ViewMutationRegistry.hide(v,next.owner) { state -> setVisibility(v,state) }
                if(old!=null && saved[v]?.owner!=old.owner)release(v,old,"role-changed")
                if(!valid())return@sequence
                if(ViewMutationRegistry.desired(v)==View.VISIBLE && v.visibility==View.GONE)FeatureTrace.featureBatched(featureId,Stage.APPLIED,shape)
                AdRuntimeEvidence.record("playerControl_" + scope.prefix + "_" + item.name)
            }
            val key = scope.prefix + ":" + item.name
            if (logged.add(key)) LogUtil.info("播放器控件识别: $key class=" + v.javaClass.name + " id=" + entry(v))
            yield(Unit)
        }
    }
}


/** Soft time budget; a single native operation cannot be preempted. */
internal object ControlScanSlice {
    fun advance(steps:Iterator<Unit>,now:()->Long,budgetMs:Long=4L,maxSteps:Int=96):Boolean {
        val start=now()
        var count=0
        while(count<maxSteps && (count==0 || now()-start<budgetMs)) {
            if(!steps.hasNext())return true
            steps.next();count++
        }
        return false
    }
}
