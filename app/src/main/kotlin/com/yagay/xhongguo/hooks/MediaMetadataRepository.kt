package com.yagay.xhongguo.hooks

import android.app.Activity

/** Read-only metadata aggregation. Preserve native source priority and
 * distinguish native engine ID from business series/episode identity. */
internal object MediaMetadataRepository {
    data class Snapshot(val series:Boolean,val engineVideoId:String?,
        val title:String?,val episode:String?,val artwork:String?,val seriesId:String?,val source:String,
        val full:FullSeriesMediaInfo.Info,val home:FullSeriesMediaInfo.Info,
        val observed:FullSeriesMediaInfo.Info)
    fun selectEpisodeLabel(fullSeries: String?, other: String?): String? {
        if (fullSeries == null) return other
        val hasCurrent = fullSeries.trim().startsWith("第") ||
            fullSeries.trim().startsWith("EP", ignoreCase = true)
        if (hasCurrent) return fullSeries
        // A verified total ("全80集") must not obscure an exact episode
        // found on the same active player via its UI or PlayEntity.
        val alternative = other?.trim()
        if (alternative != null && (alternative.startsWith("第") ||
                alternative.startsWith("EP", ignoreCase = true))) {
            return if (fullSeries.startsWith("全") &&
                !alternative.contains("全")) alternative + " · " + fullSeries
                else alternative
        }
        return fullSeries
    }

    fun seriesId(activity:Activity?,engine:Any):String? {
        val cached = FullSeriesMediaInfo.observedForEngine(engine).seriesId
        if (!cached.isNullOrBlank()) return cached
        return when (NativeBusinessResolver.page(activity,engine)) {
            NativeBusinessResolver.Page.FEED -> HomeFeedMediaInfo.read(activity,engine).seriesId
            NativeBusinessResolver.Page.SERIES -> FullSeriesMediaInfo.read(activity,engine).seriesId
            else -> null
        }
    }
    fun read(activity:Activity?,engine:Any,includeUi:Boolean,context:Any?,controller:Any?,layer:Any?):Snapshot {
        // Ownerless native audio sessions use their own verified current
        // model, never metadata from the visible (possibly unrelated) page.
        if(NativeSeriesMiniBridge.audioOwned(engine)) {
            val info=NativeSeriesMiniBridge.audioBarInfo(engine)
            return Snapshot(true,NativePlaybackSession.videoId(engine),info.title,info.episode,
                info.artworkUrl,info.seriesId,info.source,info,FullSeriesMediaInfo.Info(),FullSeriesMediaInfo.Info())
        }
        val isFullSeries = NativeBusinessResolver.page(activity,engine) == NativeBusinessResolver.Page.SERIES
        val full = if(isFullSeries) FullSeriesMediaInfo.read(activity,engine) else FullSeriesMediaInfo.Info()
        val home = if(!isFullSeries) HomeFeedMediaInfo.read(activity,engine) else FullSeriesMediaInfo.Info()
        val observed = FullSeriesMediaInfo.observedForEngine(engine)
        val play = NativePlayEntityInfo.readForEngine(engine,context,controller,layer)
        val ui = if(includeUi && activity?.hasWindowFocus()==true) NativeMediaInfo.read(activity) else NativeMediaInfo.Info()
        val title = if(isFullSeries) full.title ?: observed.title ?: ui.title ?: play.title
            else home.title ?: observed.title ?: play.title ?: ui.title
        val episode = selectEpisodeLabel(full.episode ?: home.episode ?: observed.episode,play.episode ?: ui.episode)
        val artwork = full.artworkUrl ?: home.artworkUrl ?: observed.artworkUrl ?: play.artworkUrl
        val seriesId = full.seriesId ?: home.seriesId ?: observed.seriesId
        val source = when {
            full.title != null || full.episode != null ||
                full.artworkUrl != null -> full.source
            home.title != null || home.artworkUrl != null -> home.source
            observed.title != null || observed.artworkUrl != null ->
                observed.source
            play.title != null || play.episode != null ||
                play.artworkUrl != null -> play.source
            else -> ui.source
        }
        return Snapshot(isFullSeries,NativePlaybackSession.videoId(engine),title,episode,artwork,seriesId,source,full,home,observed)
    }
}
