package com.yagay.xhongguo.hooks

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil

/** Media artwork lifetime. The active series identity is determined by the
 * metadata repository; the binding owns the request and cached bitmap.
 * An old asynchronous result cannot publish into another media session. */
internal class MediaArtworkBinding(
    private val context:()->Context?,
    private val enabled:()->Boolean,
    private val engine:()->Any?,
    private val changed:(Bitmap)->Unit,
    private val confirmed:Boolean=false,
    private val label:String="系统媒体"
) {
    var bitmap:Bitmap?=null
        private set
    private var artworkRequestUrl: String? = null
    private var artworkRequestedAt = 0L
    private var artworkFailedUrl: String? = null
    private var artworkFailedAt = 0L
    private var artworkGeneration = 0L
    private var artworkSubscription: MediaArtworkLoader.Subscription? = null
    private fun invalidateArtworkRequest() {
        artworkSubscription?.cancel()
        artworkSubscription = null
        artworkGeneration++
    }
    private var lastArtworkDiagnosticAt = 0L

    private var currentUrl:String?=null
    fun transition(sameSeries:Boolean) {
        invalidateArtworkRequest()
        artworkRequestUrl=null
        artworkRequestedAt=0L
        if(!sameSeries) {
            bitmap=null
            currentUrl=null
        }
    }
    fun clear() {
        transition(false)
        artworkFailedUrl=null
        artworkFailedAt=0L
    }
    fun update(url:String?,reason:String) {
        if(url!=null) {
            val normalized=MediaArtworkLoader.normalize(url)
            val old=MediaArtworkLoader.normalize(currentUrl)
            if(old!=null && normalized!=old) {
                // Same series may supply a different official poster. Do not
                // let an in-flight request for its previous URL win.
                transition(false)
            }
            currentUrl=url
        }
        request(currentUrl,reason)
    }
    /**
     * Artwork MUST come from official *series-level* Saas fields
     * (episodesCover/smallEpisodesCover), never from a playing video frame,
     * episodeCover, generic cover or UI ImageViews.
     * Guard each asynchronous bitmap with both engine identity and generation:
     * a previous drama must never overwrite the active media notification.
     */
    fun request(raw:String?,reason:String) {
        if (!enabled() || raw.isNullOrBlank()) return
        val ctx = context() ?: return
        val url = MediaArtworkLoader.normalize(raw)
        if (url == null) {
            val now = SystemClock.uptimeMillis()
            if (now - lastArtworkDiagnosticAt > 15000L) {
                lastArtworkDiagnosticAt = now
                LogUtil.info("$label: 原生封面字段存在，但并非可识别的 HTTPS 图片地址" +
                    " reason=$reason")
                LogUtil.incr((if(confirmed)"audioBarArtwork" else "systemMediaArtwork")+ "UrlUnsupported")
            }
            return
        }
        val now = SystemClock.uptimeMillis()
        if (url == artworkFailedUrl && now - artworkFailedAt in 0L..15_000L) return
        if (url == artworkRequestUrl && (bitmap != null ||
            now - artworkRequestedAt < 90_000L)) return
        val ownerEngine = engine() ?: return
        val playbackIdentity=NativePlaybackSession.identity(ownerEngine)
        if(confirmed && playbackIdentity==null)return
        val businessId=MediaMetadataRepository.businessIdentity(ownerEngine)
        artworkRequestUrl = url
        artworkRequestedAt = now
        val generation = artworkGeneration
        LogUtil.info("$label: 已发现原生系列海报，准备异步读取 reason=$reason")
        LogUtil.incr((if(confirmed)"audioBarArtwork" else "systemMediaArtwork")+ "Requested")
        artworkSubscription?.cancel()
        artworkSubscription = MediaArtworkLoader.load(ctx, url) { bitmap, source ->
            if (!enabled() || generation != artworkGeneration ||
                ownerEngine !== engine() ||
                artworkRequestUrl != url) return@load
            if((playbackIdentity!=null && !PlaybackDisplaySnapshot.valid(playbackIdentity)) ||
                MediaMetadataRepository.businessIdentity(ownerEngine)!=businessId) {
                artworkRequestUrl=null
                return@load
            }
            if (bitmap == null || bitmap.isRecycled) {
                artworkFailedUrl = url
                artworkFailedAt = SystemClock.uptimeMillis()
                artworkRequestUrl = null
                LogUtil.warn("$label: 封面加载失败 source=$source retryAfterMs=15000")
                LogUtil.incr((if(confirmed)"audioBarArtwork" else "systemMediaArtwork")+ "Unavailable")
            } else {
                artworkFailedUrl = null
                artworkFailedAt = 0L
                this.bitmap = bitmap
                changed(bitmap)
                LogUtil.info("$label: 媒体封面已应用 source=$source" +
                    " size=" + bitmap.width + "x" + bitmap.height)
                LogUtil.incr((if(confirmed)"audioBarArtwork" else "systemMediaArtwork")+ "Applied")
            }
        }
    }


}
