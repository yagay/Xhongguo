package com.yagay.xhongguo.hooks

import android.view.View
import android.widget.TextView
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
        // CN 7.4.7.32 runtime diagnostic: whole native like branch.
        "com.dragon.read.component.shortvideo.ssbiz.like.ui.b" to Item.LIKE,
        PREFIX+"SeriesCommentView" to Item.COMMENT,
        PREFIX+"ShortVideoShareProductAdapter" to Item.SHARE,
        PREFIX+"PugcSubscribeView" to Item.AUTHOR_CARD,
        "com.dragon.read.compose.AvatarComposeComponent" to Item.AUTHOR_CARD)
    private val signatures=WeakIdentityStore<View,String>()
    private val actions=setOf(Item.COLLECT,Item.COMMENT,Item.LIKE)
    fun resolve(snapshot:RightControlSnapshot,chosen:Set<Item>):Map<View,Item> {
        val requested=chosen.intersect(actions)
        if(requested.isEmpty())return emptyMap()
        val root=snapshot.root
        val evidence=java.util.IdentityHashMap<View,Set<Item>>()
        fun roles(v:View):Set<Item> = evidence.getOrPut(v) {
            val label=UiTraversalEngine.nodeLabels(v)
            val found=linkedSetOf<Item>()
            types.forEach { (name,item)->if(snapshot.type(v,name))found.add(item) }
            RightActionRole.label(label.text)?.let(found::add)
            RightActionRole.label(label.description)?.let(found::add)
            RightActionRole.resource(ResourceNameIndex.entry(v))?.let(found::add)
            if(v===snapshot.authorBinding?.avatar)found.add(Item.AUTHOR_CARD)
            found
        }
        fun nodes(v:View)=(listOf(v)+snapshot.subtree(v)).distinct()
        fun branchRoles(v:View)=nodes(v).flatMap { roles(it) }.toSet()
        val slots=RightControlPacking.actionSlots(root)
        val candidates=linkedMapOf<View,Item>()
        for(slot in slots) {
            val found=branchRoles(slot)
            val role=found.singleOrNull() ?: continue
            if(role in requested)candidates[slot]=role
        }
        // The legacy type contract remains usable before chain layout.
        // Label/resource-only evidence outside a verified chain must belong
        // to a unique clickable action container, not to a standalone number.
        for(role in requested) {
            if(candidates.values.any { it==role })continue
            val typed=snapshot.nodes.filter { v->types.any { (name,item)->item==role && snapshot.type(v,name) } }
            val anchors=if(typed.isNotEmpty())typed else snapshot.nodes.filter { roles(it)==setOf(role) }
            val fallback=anchors.mapNotNull { anchor->
                if(anchor===root) return@mapNotNull null
                var target=anchor
                if(anchor !in typed) {
                    while(target!==root && !(target.isClickable && target !is TextView)) {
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
            candidates.values.count { it==role }==1 &&
                candidates.keys.none { other->other!==slot && UiTraversalEngine.contains(other,slot) }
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
    fun resource(raw:String):Item? {
        val tokens=raw.replace(Regex("([a-z0-9])([A-Z])"),"$1_$2").lowercase(java.util.Locale.ROOT)
            .split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.toSet()
        // Do not equate dislike/unlike controls or unrelated menu entries.
        if(tokens.any { it in setOf("dislike","unlike","report","menu","hot","guide","toast","tip","popup","dialog") })return null
        val roles=mapOf(Item.LIKE to setOf("like","digg"),Item.COLLECT to setOf("collect","favorite"),
            Item.COMMENT to setOf("comment"),Item.SHARE to setOf("share"),Item.AUTHOR_CARD to setOf("avatar","follow","subscribe"))
        return roles.filter { (_,names)->tokens.any { it in names } }.keys.singleOrNull()
    }
}
