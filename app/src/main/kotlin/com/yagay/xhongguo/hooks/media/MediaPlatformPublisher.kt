package com.yagay.xhongguo.hooks

import android.app.NotificationManager
import android.content.Context
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.SystemClock
import com.yagay.xhongguo.LogUtil

/** Platform-only media output. Native transport/metadata collection stay on
 * the bridge's main-thread path; the worker receives immutable projections. */
internal class MediaPlatformPublisher(private val main:Handler,
    private val active:(MediaSession)->Boolean,private val epoch:()->Long) {
    private data class CardContent(val life:Long,val epoch:Long,val card:MediaCardSnapshot,
        val playing:Boolean,val previous:Boolean,val next:Boolean)
    private val queue=MediaPublicationController<CardContent>()
    private val metadataRevision=PublicationRevision<MediaCardSnapshot> { a,b->
        a.title==b.title && a.subtitle==b.subtitle && a.durationMs==b.durationMs && a.artwork===b.artwork
    }
    var requested=false
        private set
    var reported=false
        private set
    fun life()=queue.life()
    fun invalidateMetadata()=metadataRevision.invalidate()
    private fun valid(media:MediaSession,life:Long,revision:Long)=
        active(media) && queue.current(life) && epoch()==revision
    fun metadata(media:MediaSession,context:Context?,snapshot:MediaCardSnapshot,force:Boolean,settled:()->Unit) {
        val revision=epoch()
        val ticket=metadataRevision.offer(snapshot,revision,force) ?: return
        val life=life()
        queue.offer(LatestMediaPublication.Slot.METADATA) {
            var success=false
            val started=SystemClock.uptimeMillis()
            try {
                if(valid(media,life,revision)) {
                    media.setMetadata(snapshot.toPlatformMetadata())
                    success=true
                    LogUtil.info("系统媒体: 媒体信息已更新 worker=true durationMs="+snapshot.durationMs)
                    LogUtil.incr("systemMediaMetadataUpdate")
                    com.yagay.xhongguo.RuntimeStatus.report(context,"media_metadata")
                }
            } catch(error:Throwable) { LogUtil.warn("系统媒体: 更新媒体信息失败: "+error.message) }
            finally {
                UiWorkBudget.record("media-worker-metadata",started)
                main.post {
                    if(metadataRevision.complete(ticket,success) && success && !force && valid(media,life,revision))settled()
                }
            }
        }
    }
    fun state(media:MediaSession,state:PlaybackState) {
        val life=life();val revision=epoch()
        queue.offer(LatestMediaPublication.Slot.STATE) {
            if(!valid(media,life,revision))return@offer
            val started=SystemClock.uptimeMillis()
            try { media.setPlaybackState(state) }
            catch(error:Throwable) { LogUtil.warn("系统媒体: PlaybackState 更新失败: "+error.message) }
            finally { UiWorkBudget.record("media-worker-state",started) }
        }
    }
    fun notification(media:MediaSession,manager:NotificationManager,context:Context,card:MediaCardSnapshot,
                     playing:Boolean,episode:EpisodeNavigator.Controls) {
        val token=media.sessionToken
        val life=life();val revision=epoch()
        requested=true
        val content=CardContent(life,revision,card,playing,episode.previous,episode.next)
        queue.offer(LatestMediaPublication.Slot.NOTIFICATION) {
            if(!valid(media,life,revision))return@offer
            val started=SystemClock.uptimeMillis()
            if(queue.matches(content,started))return@offer
            try {
                val notification=MediaNotificationFactory.build(context,MediaSessionPlatform.CHANNEL,token,
                    card.title,card.subtitle,card.artwork,playing,episode,MediaSessionPlatform.launchIntent(context),
                    MediaSessionPlatform.TOGGLE_ACTION,MediaSessionPlatform.PREVIOUS_ACTION,MediaSessionPlatform.NEXT_ACTION)
                if(!valid(media,life,revision))return@offer
                manager.notify(MediaSessionPlatform.NOTIFICATION_ID,notification)
                queue.published(content,SystemClock.uptimeMillis())
                main.post {
                    if(valid(media,life,revision) && !reported) {
                        reported=true
                        LogUtil.info("系统媒体: MediaStyle 通知已发布 | pkg="+context.packageName+" worker=true")
                        LogUtil.incr("systemMediaNotificationPosted")
                    }
                }
            } catch(error:Throwable) {
                LogUtil.warn("系统媒体: 通知发布失败（检查红果通知权限）: "+error.javaClass.simpleName+": "+error.message)
                LogUtil.incr("systemMediaNotificationFailed")
            } finally { UiWorkBudget.record("media-worker-notification",started) }
        }
    }
    fun retire(media:MediaSession?,manager:NotificationManager?) {
        requested=false;reported=false;metadataRevision.invalidate()
        queue.retire(if(media==null && manager==null)null else ({
            runCatching { manager?.cancel(MediaSessionPlatform.NOTIFICATION_ID) }
            runCatching { media?.isActive=false;media?.release() }
        }))
    }
}
