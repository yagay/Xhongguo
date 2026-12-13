package com.yagay.xhongguo.hooks

/** Only replace the leading selector label, never the status or total. */
internal object SeriesEpisodeLabelPolicy {
    private val prefix=Regex("^\\s*(选集|合集)(?=\\s|[·・•|｜]|已完结|连载|更新|全|$)")
    private val episode=Regex("^\\s*第\\s*([0-9]{1,4})\\s*集(?:\\s|[·・•/／]|$)")
    private val total=Regex("(?:全|更新至\\s*第?)\\s*([0-9]{1,4})\\s*集")
    private val detail=Regex("(?:全\\s*[0-9]{1,4}\\s*集|已完结|连载中|更新至\\s*第?\\s*[0-9]{1,4}\\s*集)")
    /** Read the business episode number of the actual bound catalogue.
     * Never use a feed index or a different series' cached number. */
    fun nativeSeriesNumber(number:Long?,detailId:String?,videoEpisodesId:String?,videoSeriesId:String?,
                           total:Long?,count:Long?):Int? {
        if(number==null || number !in 1L..5000L)return null
        val ids=listOfNotNull(videoEpisodesId,videoSeriesId).filter { it.isNotBlank() }
        if(detailId.isNullOrBlank() || detailId !in ids)return null
        val limit=listOfNotNull(total,count).filter { it>0 }.maxOrNull()
        if(limit!=null && number>limit)return null
        return number.toInt()
    }
    /** A title lease restores only our own title, never a host's newer title
     * or any other field of the currently published model. */
    fun baselineTitle(current:String,original:String?,applied:String?):String =
        if(original!=null && applied!=null && current==applied)original else current
    fun boundTitle(number:Int?,visible:Boolean):String? =
        number?.takeIf { visible && it in 1..5000 }?.let { "第"+it+"集" }
    fun prefixRange(text:CharSequence):IntRange? {
        val match=prefix.find(text) ?: return null
        return match.groups[1]?.range
    }
    fun hasDetail(text:CharSequence)=detail.containsMatchIn(text)
    fun current(label:String?,nativeText:CharSequence):Int? {
        val n=label?.let { episode.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: return null
        if(n !in 1..5000)return null
        val count=total.find(nativeText)?.groupValues?.get(1)?.toIntOrNull()
        if(count!=null && n>count)return null
        return n
    }
    fun album(text:CharSequence)=prefix.find(text)?.groupValues?.get(1)=="合集"
    fun replace(text:String,current:Int):String? {
        val range=prefixRange(text) ?: return null
        if(current !in 1..5000)return null
        return text.replaceRange(range,"第${current}集")
    }
}
