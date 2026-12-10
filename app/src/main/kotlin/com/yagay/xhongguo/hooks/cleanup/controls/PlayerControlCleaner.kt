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
            ++scanRevision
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
        ++scanRevision
        retire("window-destroyed") { _,old->old.root.get()===root }
        PlaybackTextCleanup.restoreWithin(root)
        val rights=NativeRightControls.managedRoots().filter { inside(it,root) }
        if(rights.isNotEmpty())RightControlPacking.update(rights,emptySet(),scoped=true)
    }
    fun active(): Boolean = (!ControlRevealController.revealed() && selection.isNotEmpty()) || saved.isNotEmpty() || RightControlPacking.active() || PlaybackTextCleanup.active()
    private val earlyClasses=listOf(RIGHT,HEADER,BOTTOM,INFO_PANEL,PUGC_INFO,SERIES_TITLE_BAR,SPEED_ENTRY,
        HOT_COMMENT,CATALOG,NAV,PUBLISH_DANMAKU)
    private val earlyLabels=setOf("合集","关注","漫剧","真人剧","推荐","首页","剧场","商城","我的",
        "搜索","搜索按钮","菜单","打开菜单","左上角菜单","消息红点","未读消息红点",
        "选集","展开选集","选集入口","全屏观看","横屏观看","清屏","清屏按钮","顶部渐变遮罩","底部渐变遮罩")
    /** Identify only a native region or an existing exact semantic marker;
     * never schedule a page walk for every arbitrary View/TextView setter. */
    fun firstDrawCandidate(view:View):Boolean {
        if(ControlRevealController.revealed() || selection.isEmpty())return false
        if(saved.containsKey(view))return true
        if(exactEarlyRegion(view)!=null || NativePresentationRoles.entryRole(view)!=null || NativePresentationRoles.isNativeEntry(view))return true
        val text=if(view is TextView)view.text.toString().trim() else ""
        return text in earlyLabels || view.contentDescription?.toString()?.trim() in earlyLabels ||
            NativeUiContract.isVideoSeekBar(view)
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
            ++scanRevision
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
            type(view,BOTTOM) && NativePresentationRoles.statement(view)->Item.AI_DECLARATION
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
        ++scanRevision
        RightControlPacking.restoreAll()
        AuthorControlGroup.clear()
        PlaybackTextCleanup.restoreAll()
        val revision=scanRevision
        val previous=saved.snapshot()
        for((v,old) in previous) {
            if(revision!=scanRevision)return
            if(saved[v]!==old)continue
            saved.remove(v)
            runCatching { release(v,old,reason) }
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
        return v.takeIf { AiDeclarationPolicy.matches(ownText(label)) }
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
        if (Looper.myLooper() != Looper.getMainLooper() || !stillCurrent()) return
        val scope=when(PageEnvironment.capture(activity).page) {
            NativeBusinessResolver.Page.FEED->Scope.HOME
            NativeBusinessResolver.Page.SERIES->Scope.SERIES
            else->if(NativeBusinessResolver.isAlbumDetail(activity?.javaClass))Scope.SERIES else null
        }
        val selected=selection
        val chosen = selected.filter { it.scope == scope }.map { it.item }.toSet()
        if(ControlRevealController.revealed() || !allowed || selected.isEmpty()) {
            if(!early)restore(if(ControlRevealController.revealed())"temporary-reveal" else "disabled-or-paused")
            return
        }
        if(scope==null || chosen.isEmpty() || activity==null || activity.isDestroyed || activity.isFinishing) {
            if(!early)deferScan("no-confirmed-page")
            return
        }
        val decor = activity.window.decorView
        val revision=++scanRevision
        val playback=NativePlaybackSession.generation()
        fun valid()=stillCurrent() && playback==NativePlaybackSession.generation() && revision==scanRevision && selected===selection && activity.window.decorView===decor &&
            !activity.isDestroyed && !activity.isFinishing
        val traversal=UiTraversalEngine.current() ?: UiTraversalEngine()
        fun children(root:View)=traversal.children(root)
        val pageNodes=if(early)traversal.walk(decor,FirstDrawPolicy.MAX_PAGE_NODES+1) else children(decor)
        val partial=early && !FirstDrawPolicy.withinLimit(pageNodes.size,FirstDrawPolicy.MAX_PAGE_NODES)
        val regions=if(partial)earlyRoots.mapNotNull(::exactEarlyRegion).distinct().filter {
            it.isAttachedToWindow && inside(it,decor) && UiTraversalEngine.collect(it,FirstDrawPolicy.MAX_REGION_NODES+1).size<=FirstDrawPolicy.MAX_REGION_NODES
        }.take(4) else emptyList()
        if(partial && regions.isEmpty())return
        val nodes=if(partial)regions.flatMap { traversal.children(it) }.distinct() else pageNodes
        val rights=ArrayList<View>();val headers=ArrayList<View>();val pugc=ArrayList<View>()
        val infoPanels=ArrayList<View>();val seriesTitleBars=ArrayList<View>();val speedEntries=ArrayList<View>()
        for(node in nodes) {
            if(type(node,RIGHT))rights.add(node)
            if(type(node,HEADER))headers.add(node)
            if(type(node,PUGC_INFO))pugc.add(node)
            if(type(node,INFO_PANEL))infoPanels.add(node)
            if(scope==Scope.SERIES && type(node,SERIES_TITLE_BAR))seriesTitleBars.add(node)
            if(type(node,SPEED_ENTRY))speedEntries.add(node)
        }
        // AlbumDetailActivity also has non-player detail content; require a
        // native playback surface before using series settings there.
        if(NativeBusinessResolver.isAlbumDetail(activity.javaClass) &&
            (rights.none { it.isShown } || nodes.none { progress(it) && it.isShown })) { if(!early)deferScan("album-player-not-ready");return }
        // MainFragmentActivity also hosts other tabs; no video controls means
        // no safe identification of a visible feed.
        if (rights.none { it.isShown } && headers.none { it.isShown } && infoPanels.none { it.isShown } &&
            speedEntries.none { it.isShown || saved.containsKey(it) || saved.containsKey(it.parent as? View) } &&
            seriesTitleBars.none { it.isShown } && pugc.none { it.isShown } && nodes.none { NativePresentationRoles.catalog(it)!=null }) { if(!early)deferScan("native-regions-not-ready"); return }
        val targets = LinkedHashMap<View, Item>()
        if(!early)for(item in chosen)FeatureTrace.featureBatched(PlayerControlPolicy.Option(scope,item).key,Stage.TRIGGERED,"visible playback scan")
        val textTargets=linkedMapOf<TextView,List<IntRange>>()
        fun add(v: View?, item: Item) { if (v != null && item in chosen && v.isAttachedToWindow) targets.putIfAbsent(v, item) }
        for (bar in seriesTitleBars) {
            // ShortSeriesSingleFragment uses this SDK title bar through gs4.b:
            // left/right click listeners and title text are independent APIs.
            add(titleBarChild(bar, "getLeftIcon", "android.widget.ImageView"), Item.SERIES_BACK)
            add(titleBarChild(bar, "getRightIcon", "android.widget.ImageView"), Item.SERIES_MORE)
            val episodeText = titleBarChild(bar, "getTitleText", "android.widget.TextView")
            // Only the dedicated title-bar text is eligible, never video info or
            // the episode selector. Allow recycled blank text to become a number.
            if (episodeText != null && (ownText(episodeText).isBlank() ||
                Regex("^第\\s*[0-9]+\\s*[集话期](?:\\s*[/／]\\s*(?:共)?[0-9]+\\s*[集话期]?)?$").matches(ownText(episodeText)) ||
                saved[episodeText]?.item == Item.SERIES_EPISODE))
                add(episodeText, Item.SERIES_EPISODE)
            // Separate native SDK speed implementation, not the clean-screen bar.
            add(titleBarChild(bar, "getVideoSpeedLayout", SERIES_SPEED_LAYOUT), Item.SPEED_ENTRY)
        }
        for (speed in speedEntries) {
            // Only collapse a dedicated single-child FrameLayout wrapper, never
            // the entire action bar or a container with other controls.
            val wrapper = speed.parent as? android.widget.FrameLayout
            val target = if (wrapper != null && wrapper.childCount == 1 && wrapper.getChildAt(0) === speed) wrapper else speed
            add(target, Item.SPEED_ENTRY)
        }
        // The right-side author group is independent of the bottom author
        // name and PUGC info panel. Do not hide their follow entry globally.
        if(Item.AUTHOR_NAME in chosen)for(author in pugc)add(NativePresentationRoles.authorName(author),Item.AUTHOR_NAME)
        for(right in rights)collectRight(right,chosen,traversal,::add)
        val detailClass = "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoDetailModel"
        val dataClass = "com.dragon.read.component.shortvideo.data.saas.video.SaasVideoData"
        if(chosen.any { it in setOf(Item.AUTHOR_NAME,Item.TITLE,Item.DESCRIPTION,Item.EPISODE,Item.PREMIERE,Item.EXPAND,Item.ACTORS,Item.TAGS) })for (header in (headers+infoPanels).distinct()) {
            val regions=NativePresentationRoles.infoRegions(header)
            val sub = regions.flatMap { children(it) }.distinct()
            val post=runCatching {
                val t=Class.forName(POST,false,header.javaClass.classLoader)
                ContractResolver.typedField(header.javaClass,t)?.get(header)
            }.getOrNull()
            val userName=runCatching {
                val user=post?.javaClass?.getField("userInfo")?.get(post) ?: return@runCatching null
                user.javaClass.getField("userName").get(user) as? String
            }.getOrNull()?.trim().orEmpty()
            val titles = setOf(nativeText(header,detailClass,"episodesTitle"), nativeText(header,dataClass,"seriesName")).filter { it.isNotBlank() }.toSet()
            val descriptions = setOf(nativeText(header,detailClass,"episodesIntroduction"),nativeText(header,detailClass,"seriesIntro"),
                nativeText(header,dataClass,"videoDesc")).filter { it.isNotBlank() }.toSet()
            for (v in sub) {
                if(NativePresentationRoles.actor(v)) { add(v,Item.ACTORS);continue }
                val text = ownText(v)
                if(post!=null && v is TextView) {
                    if(userName.isNotBlank() && text in setOf(userName,"@$userName"))add(v,Item.AUTHOR_NAME)
                    // The compound episode/title text belongs to the UGC header.
                    // Keep spans and let existing DESCRIPTION/EPISODE settings control it.
                    if(AlbumControlText.episode(text)!=null) {
                        val source=PlaybackTextCleanup.original(v).toString()
                        val ranges=AlbumControlText.episodeRemoval(source,chosen)
                        if(ranges.isNotEmpty()) {
                            if(ranges.single()==source.indices) {
                                add(v,Item.DESCRIPTION)
                            } else textTargets[v]=ranges
                        }
                    }
                }
                if (text == "红果首发" && resourceRole(v,"premiere","premiere_tag","first_publish_tag")) add(v, Item.PREMIERE)
                if (v is TextView && ((text in titles && text !in descriptions) || resourceRole(v,"series_title","episode_title"))) add(v, Item.TITLE)
                if (v is TextView && ((text in descriptions && text !in titles) || resourceRole(v,"series_intro","video_desc","episode_intro"))) add(v, Item.DESCRIPTION)
                if (v is TextView && resourceRole(v,"episode_number","episode_index","episode_count")) add(v, Item.EPISODE)
                if (matches(v,"展开","收起") && resourceRole(v,"expand_button","collapse_button","expand_intro") && exactAncestor(v,HOT_COMMENT)==null) add(v, Item.EXPAND)
                // Actor visibility is based on the native celebrity layout, not an actor-shaped title.
                if (type(v,"com.dragon.read.component.shortvideo.api.scale.specialview.ShortSeriesScaleTagLayout") ||
                    type(v,"com.dragon.read.component.shortvideo.impl.seriesdetail.SeriesWithAppScaleTagLayout")) {
                    // Do not hide an actor together with unrelated tags.
                    val tags = children(v).filterIsInstance<TextView>().filter { ownText(it).isNotBlank() }
                    for (tag in tags) if (!ownText(tag).startsWith("演员")) add(tag, Item.TAGS)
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
            val covered=mutableListOf<View>()
            for(bottom in declarationHosts) {
                val target=aiDeclarationHost(bottom)
                if(target!=null) {
                    add(target,Item.AI_DECLARATION)
                    covered.add(target)
                }
            }
            // Fail open on unverified layouts. Keep the earlier exact-text
            // compatibility path, without touching unrelated image siblings.
            for(panel in nodes.filter { type(it,BOTTOM) || type(it,HEADER) || type(it,INFO_PANEL) }) {
                val labels=children(panel).filterIsInstance<TextView>().filter { label ->
                    covered.none { inside(label,it) } && resourceRole(label,"ai_statement","ai_declaration","ai_generated_label") && AiDeclarationPolicy.matches(ownText(label))
                }
                add(labels.singleOrNull(),Item.AI_DECLARATION)
            }
        }
        for(hot in nodes.filter { type(it,HOT_COMMENT) }) {
            add(hot,Item.HOT_COMMENT)
            uniqueLabel(hot,setOf("展开","收起"))?.takeIf { resourceRole(it,"hot_comment_expand","comment_expand_button") }?.let { add(it,Item.HOT_COMMENT_EXPAND) }
        }
        // Native Compose catalogue exposes an actual bound album/series model; no text/layout guessing.
        for(v in nodes)NativePresentationRoles.catalog(v)?.let { role ->
            if(role!=Item.SERIES_SELECTOR || scope==Scope.SERIES)add(v,role)
        }
        if(!partial && scope==Scope.SERIES && (Item.SERIES_SELECTOR in chosen || Item.SERIES_SELECTOR_ARROW in chosen)) {
            episodeSelector(decor,nodes,progress,::children)?.let { (entry,label)->
                add(entry,Item.SERIES_SELECTOR)
                if(label!=null)uniqueLabel(entry,setOf("展开选集","收起选集","选集展开","选集收起"))?.let { arrow->
                    if(arrow!==entry && arrow!==label)add(arrow,Item.SERIES_SELECTOR_ARROW)
                }
            }
        }
        // Album entry: identify the compact clickable row containing the
        // native album-format text. A shared progress bar may live in its
        // parent, so use only a dedicated subtree, never the whole bottom panel.
        if(!partial && chosen.any { it in setOf(Item.ALBUM_ENTRY,Item.ALBUM_NAME,Item.ALBUM_COUNT,Item.ALBUM_ICON,Item.ALBUM_ARROW) })albumEntry(decor,nodes,progress,::children)?.let { (row,label,sharedProgress)->
            if(!sharedProgress)add(row,Item.ALBUM_ENTRY) else add(label,Item.ALBUM_ENTRY)
            val sub=children(row)
            val labelSource=PlaybackTextCleanup.original(label).toString()
            val ranges=AlbumControlText.albumRemoval(labelSource,chosen)
            if(ranges.isNotEmpty() && Item.ALBUM_ENTRY !in chosen)textTargets[label]=ranges
            sub.filterIsInstance<TextView>().filter { it!==label && AlbumControlText.isCount(ownText(it)) }.singleOrNull()?.let { add(it,Item.ALBUM_COUNT) }
            // If the row uses separate title text, require the only remaining
            // nonempty label, and never hide an unknown fused label.
            if(ownText(label)=="合集")sub.filterIsInstance<TextView>().filter {
                it!==label && ownText(it).isNotBlank() && !AlbumControlText.isCount(ownText(it)) &&
                    ownText(it)!="合集" && !AiDeclarationPolicy.matches(ownText(it))
            }.singleOrNull()?.let { add(it,Item.ALBUM_NAME) }
            val icon=uniqueLabel(row,setOf("合集图标","合集标识"))?.takeIf { it!==row && it!==label && children(it).none(progress) }
            val arrow=uniqueLabel(row,setOf("展开合集","收起合集","进入合集","合集箭头","展开选集","收起选集"))?.takeIf { it!==row && it!==label && children(it).none(progress) }
            add(icon,Item.ALBUM_ICON);add(arrow,Item.ALBUM_ARROW)
            if(sharedProgress && Item.ALBUM_ENTRY in chosen) { add(icon,Item.ALBUM_ENTRY);add(arrow,Item.ALBUM_ENTRY) }
        }
        // Named native clean-screen accessors survive obfuscation of the
        // catalog toolbar owner. Invoke only within that exact namespace.
        if(Item.CLEAR_SCREEN_ENTRY in chosen)for(v in nodes) {
            if(!v.javaClass.name.startsWith("com.dragon.read.component.shortvideo.impl.catalogview."))continue
            for(getter in listOf("getCleanScreenEnterIconView","getCleanScreenExitIconView")) {
                val icon=runCatching { ContractResolver.method(v.javaClass,getter,"android.view.View")?.invoke(v) as? View }.getOrNull()
                if(icon!=null && icon!==v && inside(icon,v))add(clickableSlot(icon,v),Item.CLEAR_SCREEN_ENTRY)
            }
        }
        val nativeEntries=nodes.mapNotNull { NativePresentationRoles.entryButtons(it) }
        for(entry in nativeEntries) {
            add(entry.episode,Item.FULL_SERIES)
            add(entry.fullscreen,Item.WATCH_FULLSCREEN)
        }
        for (v in nodes) {
            if (Item.FULL_SERIES in chosen && fullSeries(v) && nativeEntries.none { inside(it.episode,v) || inside(it.fullscreen,v) }) add(v, Item.FULL_SERIES)
            if (Item.PROGRESS in chosen && progress(v)) add(v, Item.PROGRESS)
            // No text-only fullscreen fallback: native entry roles above are authoritative.
            if(resourceRole(v,"clean_screen_enter","clean_screen_exit","clean_screen_button") && exactAncestor(v,CATALOG)!=null && v.isClickable) add(v,Item.CLEAR_SCREEN_ENTRY)
            if (Item.BOTTOM_MASK in chosen && bottomMask(v)) add(v, Item.BOTTOM_MASK)
            // Strict semantic markers only. No generic ImageView/gradient matching.
            // Native publish entry is an image-based custom View; it has no reliable label.
            // Hide the entire entry, not its icon or the separate danmaku renderer/switch.
            if (type(v, PUBLISH_DANMAKU)) add(v, Item.DANMAKU)
            if(NativePauseIcon.matches(v))add(v,Item.PAUSE_ICON)
            if (resourceRole(v,"top_gradient_mask","player_top_mask") && exactEarlyRegion(v)!=null) add(v,Item.TOP_MASK)
            if (resourceRole(v,"bottom_gradient_mask","player_bottom_mask") && exactEarlyRegion(v)!=null) add(v,Item.BOTTOM_MASK)
        }
        // Native bottom navigation has independent per-tab ownership.
        // Legacy native group rules retain ownership of captured views; independent rules still handle the rest.
        // Visibility claims coexist; a legacy-owned hidden View can also have
        // an independent rule. Special non-registry native owners stay excluded.
        excludeSpecialOwners(targets,legacyOwns)
        textTargets.keys.filter { legacyOwns(it) || targets.keys.any { target->inside(it,target) } }.toList().forEach { textTargets.remove(it) }
        if(!valid())return
        if(partial)PlaybackTextCleanup.retainWithin(textTargets.keys,regions)
        else PlaybackTextCleanup.retainWithin(textTargets.keys,listOf(decor))
        for((view,ranges) in textTargets) {
            if(!valid())return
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
                reconcileVisibility(scope,targets,::valid) { v->regions.any { inside(v,it) } }
                if(valid() && rights.isNotEmpty())RightControlPacking.update(rights,ownedRightTargets(rights),scoped=true)
            } else reconcileControls(scope,targets,rights,legacyOwns,scoped=false,valid=::valid)
        }
    }
    private data class AlbumEntry(val row:View,val label:TextView,val sharesProgress:Boolean)
    private fun albumEntry(decor:View,nodes:List<View>,progress:(View)->Boolean,subtree:(View)->List<View>):AlbumEntry? {
        val dedicated=linkedMapOf<View,AlbumEntry>()
        val shared=linkedMapOf<View,AlbumEntry>()
        val density=decor.resources.displayMetrics.density
        for(label in nodes.filterIsInstance<TextView>()) {
            val labelText=SeriesEpisodeLabel.nativeText(label)
            if(!AlbumControlText.albumPrefix(labelText))continue
            val native=exactAncestor(label,CATALOG) ?:continue
            if(NativePresentationRoles.catalog(native)!=Item.ALBUM_ENTRY)continue
            var current:View?=label
            repeat(6) {
                val v=current ?: return@repeat
                current=v.parent as? View
                if(!inside(v,native))return@repeat
                val children=subtree(v)
                if(children.any { type(it,RIGHT) || type(it,HEADER) || type(it,HOT_COMMENT) })return@repeat
                val semantic=AlbumControlText.hasCombined(labelText) || children.any { AlbumControlText.isCount(ownText(it)) }
                val owned=saved[v]?.item==Item.ALBUM_ENTRY
                if(!semantic || !(owned || v.width>=decor.width*.5f &&
                        v.height in (24*density).toInt()..(96*density).toInt() &&
                        (v.isClickable || v.hasOnClickListeners())))return@repeat
                val entry=AlbumEntry(v,label,children.any(progress))
                if(entry.sharesProgress && v.isShown)shared[v]=entry
                else if(!entry.sharesProgress && (v.isShown || owned))dedicated[v]=entry
                current=null
            }
        }
        return if(dedicated.isNotEmpty())dedicated.values.singleOrNull() else shared.values.singleOrNull()
    }

    /** The same selector boundary drives explicit cleanup and the pause reveal. */
    private fun episodeSelector(decor:View,nodes:List<View>,progress:(View)->Boolean,
        subtree:(View)->List<View>,album:Boolean?=null):Pair<View,TextView?>? {
        val native=nodes.filter { v-> NativePresentationRoles.catalog(v)?.let { role ->
            (if(album==true)role==Item.ALBUM_ENTRY else role==Item.SERIES_SELECTOR) && !subtree(v).any(progress)
        }==true }.singleOrNull()
        if(native!=null)return native to null
        val candidates=linkedMapOf<View,TextView>()
        val loc=IntArray(2)
        decor.getLocationOnScreen(loc)
        val rootTop=loc[1]
        val density=decor.resources.displayMetrics.density
        for(label in nodes.filterIsInstance<TextView>()) {
            val nativeOwner=exactAncestor(label,CATALOG) ?:continue
            val nativeRole=NativePresentationRoles.catalog(nativeOwner)
            if(nativeRole!=Item.SERIES_SELECTOR && nativeRole!=Item.ALBUM_ENTRY)continue
            val raw=SeriesEpisodeLabel.nativeText(label)
            if(SeriesEpisodeLabelPolicy.prefixRange(raw)==null ||
                (album!=null && SeriesEpisodeLabelPolicy.album(raw)!=album))continue
            var node:View?=label
            repeat(6) {
                val candidate=node ?: return@repeat
                node=candidate.parent as? View
                if(!inside(candidate,nativeOwner))return@repeat
                val children=subtree(candidate)
                val detail=children.filterIsInstance<TextView>().joinToString(" ") { SeriesEpisodeLabel.nativeText(it) }
                if(!SeriesEpisodeLabelPolicy.hasDetail(detail))return@repeat
                if(children.any { progress(it) || type(it,RIGHT) || type(it,HOT_COMMENT) ||
                        matches(it,"清屏","退出清屏","全屏观看") })return@repeat
                val previouslyHidden=saved[candidate]?.item==Item.SERIES_SELECTOR
                candidate.getLocationOnScreen(loc)
                val bounded=candidate.width>=decor.width*.60f &&
                    candidate.height in (26*density).toInt()..(72*density).toInt() &&
                    loc[1]-rootTop>=decor.height*.72f && loc[1]-rootTop+candidate.height<=decor.height
                if(previouslyHidden || bounded && (candidate.isClickable || candidate.hasOnClickListeners())) {
                    candidates[candidate]=label
                    node=null
                }
            }
        }
        if(candidates.isNotEmpty())return candidates.entries.singleOrNull()?.let { it.key to it.value }
        return nodes.singleOrNull { album!=true && type(it,CATALOG) && desc(it) in setOf("选集","展开选集","选集入口") }
            ?.let { it to null }
    }

    fun pauseEpisodeSelector(owner:Activity):View? {
        val engine=NativePlaybackSession.currentFor(owner)
        if(NativeBusinessResolver.page(owner,engine)!=NativeBusinessResolver.Page.SERIES)return null
        val decor=owner.window.decorView
        val traversal=UiTraversalEngine.current() ?: UiTraversalEngine()
        val nodes=traversal.children(decor)
        val album=NativeEpisodeQueue.read(owner,engine)?.let { it.item.group.kind==NativeEpisodeQueue.Kind.ALBUM }
        return episodeSelector(decor,nodes,NativeUiContract::isVideoSeekBar,traversal::children,album)?.first
            ?: if(album!=false)albumEntry(decor,nodes,NativeUiContract::isVideoSeekBar,traversal::children)
                ?.let { if(it.sharesProgress)it.label else it.row } else null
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
        val currentRoots=targets.keys.map { it.rootView }.toSet()
        val stale = saved.keys().filter { v-> affected(v) && targets.keys.none { it===v } &&
            saved[v]?.let { !retained(v,it) || (v.rootView in currentRoots && it.scope!=scope) }==true }
        for (v in stale) {
            if(!valid())return
            val old = saved.remove(v) ?: continue
            release(v,old,"target-invalidated")
        }
        for ((v,item) in targets) {
            if(!valid())return
            val featureId=PlayerControlPolicy.Option(scope,item).key
            val shape=v.javaClass.name+" id="+entry(v)+" parent="+(v.parent as? View)?.javaClass?.name
            FeatureTrace.featureBatched(featureId,Stage.MATCHED,shape)
            if(v.visibility==View.VISIBLE || ViewMutationRegistry.owns(v) || item==Item.AUTHOR_CARD || stableNativeRole(v,item)) {
                val next=capture(scope,item,v)
                val old=saved.put(v,next)
                ViewMutationRegistry.hide(v,next.owner) { state -> setVisibility(v,state) }
                if(old!=null && saved[v]?.owner!=old.owner)release(v,old,"role-changed")
                if(!valid())return
                if(ViewMutationRegistry.desired(v)==View.VISIBLE && v.visibility==View.GONE)FeatureTrace.featureBatched(featureId,Stage.APPLIED,shape)
                AdRuntimeEvidence.record("playerControl_" + scope.prefix + "_" + item.name)
            }
            val key = scope.prefix + ":" + item.name
            if (logged.add(key)) LogUtil.info("播放器控件识别: $key class=" + v.javaClass.name + " id=" + entry(v))
        }
    }
}
