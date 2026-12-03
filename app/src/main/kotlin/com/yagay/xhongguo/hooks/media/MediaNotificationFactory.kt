package com.yagay.xhongguo.hooks

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.session.MediaSession

/** Stateless Android notification construction; session lifecycle, revision
 * checks, deduplication and actual publication remain in the bridge. */
internal object MediaNotificationFactory {
    fun build(ctx:Context,channel:String,token:MediaSession.Token,title:String,subtitle:String,
              artwork:Bitmap?,playing:Boolean,episode:EpisodeNavigator.Controls,launch:Intent?,
              toggleAction:String,previousAction:String,nextAction:String):Notification {
        val action = Intent(toggleAction).setPackage(ctx.packageName)
        val toggleIntent = PendingIntent.getBroadcast(ctx, MediaSessionPlatform.requestCode(790114), action,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val icon = if (playing) android.R.drawable.ic_media_pause
            else android.R.drawable.ic_media_play
        return Notification.Builder(ctx, channel)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setOnlyAlertOnce(true)
            .setOngoing(playing)
            .setShowWhen(false)
            .setContentIntent(
                PendingIntent.getActivity(ctx, MediaSessionPlatform.requestCode(790115),
                    launch ?: Intent(Intent.ACTION_MAIN)
                        .setPackage(ctx.packageName),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
            .apply {
                val actionIndices = ArrayList<Int>()
                var actionNumber = 0
                if (episode.previous) {
                    val prev = PendingIntent.getBroadcast(ctx, MediaSessionPlatform.requestCode(790116),
                        Intent(previousAction).setPackage(ctx.packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "上一集", prev).build())
                    actionIndices.add(actionNumber++)
                }
                addAction(Notification.Action.Builder(
                    icon, if (playing) "暂停" else "播放", toggleIntent).build())
                actionIndices.add(actionNumber++)
                if (episode.next) {
                    val next = PendingIntent.getBroadcast(ctx, MediaSessionPlatform.requestCode(790117),
                        Intent(nextAction).setPackage(ctx.packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                    addAction(Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "下一集", next).build())
                    actionIndices.add(actionNumber++)
                }
                setStyle(Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(*actionIndices.toIntArray()))
            }
            .apply {
                // Fallback for older/expanded notifications; Android 13+
                // media cards use ART/DISPLAY_ICON in MediaMetadata.
                artwork?.let { art ->
                    if (!art.isRecycled) setLargeIcon(art)
                }
            }
            .build()
    }
}
