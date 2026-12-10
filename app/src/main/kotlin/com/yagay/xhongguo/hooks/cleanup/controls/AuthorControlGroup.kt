package com.yagay.xhongguo.hooks

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import com.yagay.xhongguo.LogUtil
import java.lang.ref.WeakReference

/** The avatar, follow badge and its followed-state replacement are one
 * visibility group. No global '+' search and no generic right-column hide. */
internal object AuthorControlGroup {
    private const val AVATAR="com.dragon.read.compose.AvatarComposeComponent"
    private const val FOLLOW="com.dragon.read.component.shortvideo.impl.infopanel.presenters.maininfo.pugc.PugcFollowButton"
    private val avatarLabels=setOf("头像","作者头像","用户头像","创作者头像","个人头像")
    private val plusLabels=setOf("+","＋")
    private val followLabels=setOf("关注","关注作者","加关注","取消关注","已关注","关注按钮","关注加号","关注用户","关注创作者","+","＋")
    private val otherLabels=setOf("点赞","取消点赞","喜欢","收藏","取消收藏","评论","打开评论","分享","转发","更多","举报")
    private data class Retained(val anchor:WeakReference<View>,val badge:WeakReference<View>,
        val parent:WeakReference<ViewGroup>)
    private val retained=WeakIdentityStore<View,List<Retained>>()
    private val signatures=WeakIdentityStore<View,String>()
    fun clear() { retained.clear();signatures.clear() }
    private fun type(v:View,name:String)=NativeMetadataAccess.extendsType(v.javaClass,name)
    private fun text(v:View)=UiTraversalEngine.nodeLabels(v).text
    private fun desc(v:View)=UiTraversalEngine.nodeLabels(v).description
    private fun matches(v:View,labels:Set<String>)=text(v) in labels || desc(v) in labels
    private fun inside(v:View,root:View):Boolean {
        var p:View?=v
        while(p!=null) { if(p===root)return true;p=p.parent as? View }
        return false
    }
    private fun foreign(v:View)=matches(v,otherLabels) || RightActionGroup.nativeRoles(v).any { it!=com.yagay.xhongguo.PlayerControlPolicy.Item.AUTHOR_CARD } ||
        (text(v).isNotBlank() && text(v) !in avatarLabels && text(v) !in followLabels)
    private fun rect(v:View):Rect? {
        if(v.width<=0 || v.height<=0)return null
        val p=IntArray(2);v.getLocationOnScreen(p)
        return Rect(p[0],p[1],p[0]+v.width,p[1]+v.height)
    }
    private fun compactBadge(anchor:View,badge:View):Boolean {
        val a=rect(anchor) ?: return false
        val b=rect(badge) ?: return false
        return AuthorGroupPolicy.overlapsBadge(a.left,a.top,a.right,a.bottom,b.left,b.top,b.right,b.bottom)
    }
    private fun claimedWithin(v:View,right:View):Boolean {
        var cursor:View?=v
        while(cursor!=null && cursor!==right) {
            if(ViewMutationRegistry.owns(cursor,"player-control:"+com.yagay.xhongguo.PlayerControlPolicy.Option(com.yagay.xhongguo.PlayerControlPolicy.Scope.HOME,com.yagay.xhongguo.PlayerControlPolicy.Item.AUTHOR_CARD).key) ||
                ViewMutationRegistry.owns(cursor,"player-control:"+com.yagay.xhongguo.PlayerControlPolicy.Option(com.yagay.xhongguo.PlayerControlPolicy.Scope.SERIES,com.yagay.xhongguo.PlayerControlPolicy.Item.AUTHOR_CARD).key))return true
            cursor=cursor.parent as? View
        }
        return false
    }
    /** Layout parameters are supplementary evidence before the first layout.
     * Only a native avatar delegate's own compact bottom-centred FrameLayout
     * sibling qualifies; generic images and match-parent wrappers do not. */
    private fun nativeBadgeLayout(anchor:View,badge:View):Boolean {
        val lp=badge.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return false
        val ap=anchor.layoutParams ?: return false
        val aw=anchor.width.takeIf { it>0 } ?: ap.width
        val ah=anchor.height.takeIf { it>0 } ?: ap.height
        if(aw<=0 || ah<=0 || lp.width<=0 || lp.height<=0 ||
            lp.width>aw*.8f || lp.height>ah*.8f)return false
        return lp.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK==android.view.Gravity.BOTTOM &&
            lp.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK==android.view.Gravity.CENTER_HORIZONTAL
    }
    fun resolve(snapshot:RightControlSnapshot,index:UiTraversalEngine):List<View> {
        val right=snapshot.root
        val nodes=snapshot.nodes
        val binding=snapshot.authorBinding
        fun matches(v:View,labels:Set<String>)=snapshot.matches(v,labels)
        val anchors=(listOfNotNull(binding?.avatar)+nodes.filter {
            type(it,AVATAR) || (it is ImageView && matches(it,avatarLabels) &&
                RightActionGroup.nativeRoles(it).contains(com.yagay.xhongguo.PlayerControlPolicy.Item.AUTHOR_CARD))
        }).distinct().filter { it!==right && inside(it,right) }
        // The native author delegate applies visibility to the avatar and
        // PugcSubscribeView separately. Its badge can be unlabelled, outside
        // the avatar bounds, or attached before the avatar stub inflates.
        val nativeFollow=nodes.filter {
            it!==right && AuthorGroupPolicy.isNativeSubscribe(it.javaClass.name) && inside(it,right)
        }
        if(anchors.isEmpty()) {
            retained.remove(right)
            return nativeFollow
        }
        val related=binding?.delegateViews.orEmpty().toSet()
        val targets=linkedSetOf<View>().apply { addAll(nativeFollow) }
        val nextRetained=ArrayList<Retained>()
        fun safe(v:View)=v!==right && !RightControlPacking.isPackingGroup(right,v) &&
            index.children(v).none(::foreign)
        fun explicit(v:View)=AuthorGroupPolicy.isNativeSubscribe(v.javaClass.name) || type(v,FOLLOW) ||
            (v in related && matches(v,followLabels) && !matches(v,plusLabels))
        for(anchor in anchors) {
            targets.add(anchor)
            // Search only the immediate avatar ancestry, stopping at the
            // native action chain. A badge can be a sibling, including an
            // unlabelled drawable or a Compose-hosted state replacement.
            var branch=anchor
            for(depth in 0 until 5) {
                val parent=branch.parent as? ViewGroup ?: break
                if(!inside(parent,right))break
                val boundary=parent===right || RightControlPacking.isPackingGroup(right,parent)
                val siblings=index.direct(parent).filter { it!==branch && !inside(anchor,it) }
                val accepted=ArrayList<View>()
                for(sibling in siblings) {
                    if(!safe(sibling))continue
                    val contents=index.children(sibling)
                    val labelled=contents.any(::explicit)
                    val delegated=contents.any { it in related && it!==anchor && !inside(anchor,it) }
                    val prior=retained[right].orEmpty().any {
                        it.anchor.get()===anchor && it.badge.get()===sibling && it.parent.get()===parent &&
                            claimedWithin(sibling,right)
                    }
                    val geometry=compactBadge(anchor,sibling)
                    val nativeAnchor=binding?.avatar===anchor || type(anchor,AVATAR)
                    val explicitPlus=contents.any { matches(it,plusLabels) }
                    // A verified native avatar and a unique small overlapping
                    // sibling may share the action-chain parent; the actual
                    // overlap (not merely a '+' label) is required there.
                    val inferred=(geometry && (!boundary || nativeAnchor)) ||
                        (delegated && nativeBadgeLayout(anchor,sibling)) ||
                        (!boundary && nativeAnchor && geometry && explicitPlus)
                    if(labelled || prior || inferred)accepted.add(sibling)
                }
                // A non-labelled geometric candidate must be unique: never
                // guess between two neighbouring anonymous action branches.
                val inferred=accepted.filter { v->index.children(v).none(::explicit) &&
                    retained[right].orEmpty().none { it.anchor.get()===anchor && it.badge.get()===v &&
                        it.parent.get()===parent && claimedWithin(v,right) } }
                val badges=accepted.filter { it !in inferred || inferred.size==1 }
                for(badge in badges) {
                    targets.add(badge)
                    nextRetained.add(Retained(WeakReference(anchor),WeakReference(badge),WeakReference(parent)))
                }
                if(boundary || !safe(parent))break
                // Whole native slot if every sibling is proven to belong to
                // the author branch. This keeps packing and restoration atomic
                // even when the host gives the plus its own child View.
                if(siblings.all { it in badges }) {
                    targets.add(parent)
                    branch=parent
                } else break
            }
        }
        // A labelled native follow widget may be in a separate wrapper.
        // Preserve the exact semantic fallback within the verified right root,
        // but never treat a bare '+' elsewhere in the column as follow.
        for(node in nodes)if(node!==right && explicit(node) && safe(node)) {
            val slot=RightControlPacking.slotFor(right,node)
            targets.add(if(safe(slot))slot else node)
        }
        retained[right]=nextRetained
        val outer=targets.filter { v->targets.none { it!==v && inside(v,it) } }
        val signature="anchors="+anchors.size+" nativeFollow="+nativeFollow.size+" badgeBranches="+nextRetained.size+" targets="+outer.joinToString(",") {
            it.javaClass.simpleName+"#"+ResourceNameIndex.entry(it)
        }
        if(signatures.put(right,signature)!=signature)LogUtil.info("右侧作者控件组: "+signature)
        return outer
    }
}

/** Pure bounded local-overlay check; never applied to arbitrary screen icons. */
internal object AuthorGroupPolicy {
    fun isNativeSubscribe(className:String)=
        className=="com.dragon.read.component.shortvideo.impl.rightview.PugcSubscribeView"

    fun overlapsBadge(al:Int,at:Int,ar:Int,ab:Int,bl:Int,bt:Int,br:Int,bb:Int):Boolean {
        val aw=ar-al;val ah=ab-at;val bw=br-bl;val bh=bb-bt
        if(aw<=0 || ah<=0 || bw<=0 || bh<=0)return false
        if(bw>aw*.8f || bh>ah*.8f)return false
        val centerX=(bl+br)/2f;val centerY=(bt+bb)/2f
        val horizontal=centerX in (al-aw*.15f)..(ar+aw*.15f)
        val vertical=centerY in (at+ah*.5f)..(ab+ah*.35f)
        val overlap=minOf(ar,br)>maxOf(al,bl) && bt<=ab+ah*.2f && bb>=at+ah*.5f
        return horizontal && vertical && overlap
    }
}
