package com.yagay.xhongguo.hooks

import android.view.View
import android.widget.TextView
import android.view.ViewGroup
import com.yagay.xhongguo.PlayerControlPolicy
import com.yagay.xhongguo.LogUtil
import com.yagay.xhongguo.PlayerControlPolicy.Item

/** One whole native action branch, never a number-only visibility claim.
 * Roles must be evidenced by the existing native types or exact semantic
 * accessibility/resource names inside the verified right interaction root.
 * Never identify an action by order, coordinates or arbitrary number text. */
internal object RightActionGroup {
    private const val PREFIX="com.dragon.read.component.shortvideo.impl.rightview."
    private val types=mapOf(
        PREFIX+"preload.ShortVideoCollectPreloadSlot" to Item.COLLECT,
        PREFIX+"preload.ShortVideoLikePreloadSlot" to Item.LIKE,
        PREFIX+"SeriesCommentView" to Item.COMMENT,
        PREFIX+"ShortVideoShareProductAdapter" to Item.SHARE,
        PREFIX+"PugcSubscribeView" to Item.AUTHOR_CARD,
        "com.dragon.read.compose.AvatarComposeComponent" to Item.AUTHOR_CARD)
    private val signatures=WeakIdentityStore<View,String>()
    private val actions=PlayerControlPolicy.rightItems-Item.AUTHOR_CARD
    private val classRoles=object:LinkedHashMap<Class<*>,Set<Item>>(128,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<Class<*>,Set<Item>>)=size>256
    }
    @Synchronized fun nativeRoles(view:View):Set<Item> = classRoles.getOrPut(view.javaClass) {
        val roles=linkedSetOf<Item>()
        types.forEach { (name,item)->if(NativeMetadataAccess.extendsType(view.javaClass,name))roles.add(item) }
        var type:Class<*>?=view.javaClass
        while(type!=null) {
            RightActionRole.nativeClass(type.name)?.let(roles::add)
            type=type.superclass
        }
        roles.toSet()
    }
    fun resolve(snapshot:RightControlSnapshot,chosen:Set<Item>,traversal:UiTraversalEngine):Map<View,Item> {
        val requested=chosen.intersect(PlayerControlPolicy.rightItems)
        val requestedActions=requested.intersect(actions)
        if(requested.isEmpty())return emptyMap()
        val root=snapshot.root
        val evidence=java.util.IdentityHashMap<View,Set<Item>>()
        fun roles(v:View):Set<Item> = evidence.getOrPut(v) {
            snapshot.actionBindings[v]?.let { return@getOrPut setOf(it) }
            val found=linkedSetOf<Item>()
            found.addAll(nativeRoles(v))
            // Labels are diagnostic/corroborating only. A role requires a
            // native UI type, bound presenter, or semantic resource within
            // the verified right-control root.
            if(found.isEmpty())RightActionRole.resource(ResourceNameIndex.entry(v))?.let(found::add)
            if(v===snapshot.authorBinding?.avatar)found.add(Item.AUTHOR_CARD)
            found
        }
        val branchNodes=java.util.IdentityHashMap<View,List<View>>()
        val branchEvidence=java.util.IdentityHashMap<View,Set<Item>>()
        fun nodes(v:View)=branchNodes.getOrPut(v) { (listOf(v)+snapshot.subtree(v)).distinct() }
        fun branchRoles(v:View)=branchEvidence.getOrPut(v) { nodes(v).flatMap { roles(it) }.toSet() }
        val slots=RightControlPacking.actionSlots(root)
        val candidates=linkedMapOf<View,Item>()
        // Native presenter bindings are authoritative even if a Compose view has no text or accessibility label.
        val proven=linkedMapOf<View,Item>()
        for((anchor,role) in snapshot.actionBindings) {
            if(role !in requestedActions)continue
            val containing=slots.filter { it===anchor || UiTraversalEngine.contains(it,anchor) }
            val slot=containing.singleOrNull()
            val target=if(slot!=null && snapshot.actionBindings.none { (other,otherRole)->otherRole!=role && UiTraversalEngine.contains(slot,other) } &&
                branchRoles(slot).all { it==role })slot else anchor
            proven[target]=role
        }
        candidates.putAll(proven)
        for(slot in slots) {
            val found=branchRoles(slot)
            val role=found.singleOrNull() ?: continue
            if(role in requestedActions && role !in proven.values && proven.keys.none { UiTraversalEngine.contains(slot,it) || UiTraversalEngine.contains(it,slot) })candidates[slot]=role
        }
        // Outside a verified native slot, require a dedicated action view or
        // a unique clickable container. Never claim a standalone text label.
        for(role in requestedActions) {
            if(candidates.values.any { it==role })continue
            val typed=snapshot.nodes.filter { v->v !is TextView && role in nativeRoles(v) }
            val anchors=if(typed.isNotEmpty())typed else snapshot.nodes.filter { roles(it)==setOf(role) }
            val fallback=anchors.mapNotNull { anchor->
                if(anchor===root) return@mapNotNull null
                val containing=slots.filter { it===anchor || UiTraversalEngine.contains(it,anchor) }
                if(containing.isNotEmpty())return@mapNotNull containing.singleOrNull()?.takeIf { branchRoles(it)==setOf(role) }
                var target=anchor
                if(anchor !in typed) {
                    while(target!==root && !(target.isClickable && target is ViewGroup)) {
                        target=target.parent as? View ?: return@mapNotNull null
                    }
                    if(target===root)return@mapNotNull null
                }
                val promoted=RightControlPacking.slotFor(root,target)
                promoted.takeIf { it!==root && !RightControlPacking.isPackingGroup(root,it) && branchRoles(it)==setOf(role) }
            }.distinct()
            // Multiple independent matches are ambiguous. Nested matches
            // are the same action: use the outermost proven container.
            val outer=fallback.filter { v->fallback.none { it!==v && UiTraversalEngine.contains(it,v) } }
            outer.singleOrNull()?.let { candidates[it]=role }
        }
        // Do not hide two ambiguous action slots for the same role. Different
        // native roots are scanned separately; each gets its own validation.
        val result=candidates.filter { (slot,role)->
            (slot in proven || candidates.values.count { it==role }==1) &&
                candidates.keys.none { other->other!==slot && UiTraversalEngine.contains(other,slot) }
        }.toMutableMap()
        if(Item.AUTHOR_CARD in requested) {
            // Avatar and follow badge can be separate native views, but share
            // one setting and one owner. Reject a target overlapping another action.
            for(target in AuthorControlGroup.resolve(snapshot,traversal)) {
                if(branchRoles(target).any { it!=Item.AUTHOR_CARD })continue
                if(result.keys.any { it===target || UiTraversalEngine.contains(it,target) || UiTraversalEngine.contains(target,it) })continue
                result[target]=Item.AUTHOR_CARD
            }
        }
        val missing=requested-result.values.toSet()
        val signature="requested="+requested.sortedBy { it.name }+" matched="+result.values.sortedBy { it.name }+
            " missing="+missing.sortedBy { it.name }+" chain="+slots.size+
            " branches="+slots.take(12).joinToString(";") {
                val roleEvidence=branchRoles(it)
                val detail=if(roleEvidence.isEmpty()) nodes(it).take(16).joinToString(",") { child ->
                    child.javaClass.name+"#"+ResourceNameIndex.entry(child)+
                        "(click="+child.isClickable+",v="+child.visibility+")"
                } else ""
                it.javaClass.name+"#"+ResourceNameIndex.entry(it)+":"+roleEvidence.sortedBy { role->role.name }+
                    if(detail.isEmpty()) "" else "{"+detail+"}"
            }
        if(signatures.put(root,signature)!=signature)LogUtil.info("右侧整组控件: "+signature)
        return result
    }
}

/** Pure evidence classifier: exact action names and optional numeric suffix.
 * Resource names are resolved from actual native nodes, never numeric IDs. */
internal object RightActionRole {
    /** Semantic UI namespace, independent of the obfuscated leaf class name. */
    fun nativeClass(name:String):Item? {
        val prefix="com.dragon.read.component.shortvideo.ssbiz."
        if(!name.startsWith(prefix))return null
        val parts=name.removePrefix(prefix).split('.')
        val role=if(parts.size>=4 && parts[0]=="rightinteraction" && parts[2]=="ui")parts[1]
            else if(parts.size>=3 && parts[1]=="ui")parts[0] else return null
        return when(role) {
            "like" -> Item.LIKE
            "collect" -> Item.COLLECT
            "comment" -> Item.COMMENT
            "share" -> Item.SHARE
            else -> null
        }
    }
    private val count=Regex("^[0-9]+(?:[.,][0-9]+)?(?:万|亿|[kKwWmM])?$")
    private val labels=mapOf(
        Item.LIKE to setOf("点赞","取消点赞","已点赞","喜欢","点赞按钮"),
        Item.COLLECT to setOf("收藏","取消收藏","已收藏","收藏按钮"),
        Item.COMMENT to setOf("评论","打开评论","评论按钮"),
        Item.SHARE to setOf("分享","分享按钮","转发"),
        Item.AUTHOR_CARD to setOf("头像","作者头像","关注","关注作者","取消关注","已关注","关注加号","+","＋"))
    fun label(raw:String):Item? {
        val value=raw.trim()
        return labels.filter { (_,names)->names.any { name->
            value==name || value.startsWith(name) && count.matches(value.removePrefix(name).trim().trimStart(':','：',',','，'))
        } }.keys.singleOrNull()
    }
    private val camelBoundary=Regex("([a-z0-9])([A-Z])")
    private val tokenBoundary=Regex("[^a-z0-9]+")
    private val resourceCache=object:LinkedHashMap<String,Item?>(128,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Item?>)=size>512
    }
    @Synchronized fun resource(raw:String):Item? {
        if(raw.isEmpty())return null
        if(resourceCache.containsKey(raw))return resourceCache[raw]
        return classifyResource(raw).also { resourceCache[raw]=it }
    }
    private fun classifyResource(raw:String):Item? {
        val tokens=raw.replace(camelBoundary,"$1_$2").lowercase(java.util.Locale.ROOT)
            .split(tokenBoundary).filter { it.isNotEmpty() }.toSet()
        // Do not equate dislike/unlike controls or unrelated menu entries.
        if(tokens.any { it in setOf("dislike","unlike","report","menu","hot","guide","toast","tip","popup","dialog") })return null
        val roles=mapOf(Item.LIKE to setOf("like","digg"),Item.COLLECT to setOf("collect","favorite"),
            Item.COMMENT to setOf("comment"),Item.SHARE to setOf("share"),Item.AUTHOR_CARD to setOf("avatar","follow","subscribe"))
        return roles.filter { (_,names)->tokens.any { it in names } }.keys.singleOrNull()
    }
}
