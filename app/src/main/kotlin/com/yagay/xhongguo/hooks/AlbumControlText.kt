package com.yagay.xhongguo.hooks

import com.yagay.xhongguo.PlayerControlPolicy.Item

/** Exact standalone album display format; no generic substring deletion. */
internal object AlbumControlText {
    private val combined=Regex("^\\s*合集\\s*[·・•|｜]\\s*(.+?)\\s*[·・•|｜]\\s*((?:更新至(?:第)?|全|共)\\s*[0-9]{1,5}\\s*集|已完结)\\s*$")
    private val episode=Regex("^\\s*(第\\s*[0-9]{1,5}\\s*集)\\s*[|｜·・•]\\s*(.+)$",RegexOption.DOT_MATCHES_ALL)
    private val count=Regex("^(?:更新至(?:第)?|全|共)\\s*[0-9]{1,5}\\s*集$|^已完结$")
    fun isCount(s:String)=count.matches(s.trim())
    fun album(s:String)=combined.matchEntire(s)
    fun episode(s:String)=episode.matchEntire(s)
    private val short=Regex("^\\s*合集\\s*[·・•|｜]\\s*((?:更新至(?:第)?|全|共)\\s*[0-9]{1,5}\\s*集|已完结)\\s*$")
    fun albumPrefix(s:String)=s.trim()=="合集" || hasCombined(s)
    fun hasCombined(s:String)=combined.matches(s) || short.matches(s)
    /** Remove spans by validated group boundaries, retain original styling on remaining text. */
    fun albumRemoval(s:String,chosen:Set<Item>):List<IntRange> {
        val m=album(s) ?: return if(short.matches(s) && Item.ALBUM_COUNT in chosen) listOf((s.indexOf("合集")+2)..s.lastIndex) else emptyList()
        val name=m.groups[1]!!.range
        val status=m.groups[2]!!.range
        return when {
            Item.ALBUM_NAME in chosen && Item.ALBUM_COUNT in chosen -> listOf(name.first..s.lastIndex)
            Item.ALBUM_NAME in chosen -> listOf(name.first until status.first)
            Item.ALBUM_COUNT in chosen -> listOf((name.last+1)..s.lastIndex)
            else->emptyList()
        }.map { r->
            if(Item.ALBUM_NAME in chosen && Item.ALBUM_COUNT in chosen) {
                val prefix=s.substring(0,name.first).trimEnd().trimEnd('·','・','•','|','｜').trimEnd()
                prefix.length..s.lastIndex
            } else r
        }
    }
    fun episodeRemoval(s:String,chosen:Set<Item>):List<IntRange> {
        val m=episode(s) ?: return emptyList()
        return when {
            Item.DESCRIPTION in chosen && Item.EPISODE in chosen->listOf(s.indices)
            Item.DESCRIPTION in chosen->listOf((m.groups[1]!!.range.last+1)..s.lastIndex)
            Item.EPISODE in chosen->listOf(0 until m.groups[2]!!.range.first)
            else->emptyList()
        }
    }
}
