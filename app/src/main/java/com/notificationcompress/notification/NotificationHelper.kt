package com.notificationcompress.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.notificationcompress.MainActivity
import com.notificationcompress.R
import com.notificationcompress.data.VideoThumbnailLoader
import com.notificationcompress.model.Formatters
import com.notificationcompress.model.VideoItem
import java.util.UUID
import kotlin.math.abs

object NotificationHelper {
    const val CHANNEL_NEW_VIDEO = "new_video_prompt"
    const val CHANNEL_PROGRESS = "compression_progress"
    const val CHANNEL_COMPLETE = "compression_complete"

    const val EXTRA_CUSTOM_VIDEO_URI = "extra_custom_video_uri"
    const val EXTRA_CUSTOM_VIDEO_NAME = "extra_custom_video_name"
    const val EXTRA_CUSTOM_VIDEO_SIZE = "extra_custom_video_size"
    const val EXTRA_CUSTOM_VIDEO_DURATION = "extra_custom_video_duration"
    const val EXTRA_NOTIFICATION_ID = "extra_notification_id"

    private const val NEW_VIDEO_ID_BASE = 10_000
    private const val COMPLETE_ID_BASE = 20_000
    private const val FAILED_ID_BASE = 30_000

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val newVideoChannel = NotificationChannel(
            CHANNEL_NEW_VIDEO,
            "New Video Recorded",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Prompts to compress newly recorded videos"
        }

        val progressChannel = NotificationChannel(
            CHANNEL_PROGRESS,
            "Video Compression Progress",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Shows ongoing video compression progress"
            setSound(null, null)
            enableVibration(false)
        }

        val completeChannel = NotificationChannel(
            CHANNEL_COMPLETE,
            "Compression Complete",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Notifies prominently when video compression finishes or fails"
        }

        manager.createNotificationChannels(
            listOf(newVideoChannel, progressChannel, completeChannel)
        )
    }

    fun showNewVideoPrompt(context: Context, video: VideoItem, defaultTargetMb: Double) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val notificationId = NEW_VIDEO_ID_BASE + (abs(video.id) % 10_000L).toInt()
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val openMainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CUSTOM_VIDEO_URI, video.uri.toString())
            putExtra(EXTRA_CUSTOM_VIDEO_NAME, video.displayName)
            putExtra(EXTRA_CUSTOM_VIDEO_SIZE, video.sizeBytes)
            putExtra(EXTRA_CUSTOM_VIDEO_DURATION, video.durationMs)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }

        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId * 10 + 1,
            openMainIntent,
            pendingFlags,
        )

        val compressIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_COMPRESS_DEFAULT
            putExtra(NotificationActionReceiver.EXTRA_VIDEO_URI, video.uri.toString())
            putExtra(NotificationActionReceiver.EXTRA_DISPLAY_NAME, video.displayName)
            putExtra(NotificationActionReceiver.EXTRA_ORIGINAL_SIZE_BYTES, video.sizeBytes)
            putExtra(NotificationActionReceiver.EXTRA_TARGET_MB, defaultTargetMb)
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }
        val compressPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 2,
            compressIntent,
            pendingFlags,
        )

        val customPendingIntent = PendingIntent.getActivity(
            context,
            notificationId * 10 + 3,
            openMainIntent,
            pendingFlags,
        )

        val dismissIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_DISMISS
            putExtra(EXTRA_NOTIFICATION_ID, notificationId)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId * 10 + 4,
            dismissIntent,
            pendingFlags,
        )

        val thumbnail = VideoThumbnailLoader.loadNotificationThumbnail(context, video.uri)
        val titleText = "New video recorded (${Formatters.formatBytes(video.sizeBytes)})"
        val contentText = "Compress ${video.displayName}?"

        val builder = NotificationCompat.Builder(context, CHANNEL_NEW_VIDEO)
            .setSmallIcon(R.drawable.ic_stat_compress)
            .setContentTitle(titleText)
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(
                0,
                "Compress <${Formatters.formatMbLabel(defaultTargetMb)}",
                compressPendingIntent,
            )
            .addAction(0, "Custom", customPendingIntent)
            .addAction(0, "Dismiss", dismissPendingIntent)

        if (thumbnail != null) {
            builder.setLargeIcon(thumbnail)
            builder.setStyle(
                NotificationCompat.BigPictureStyle()
                    .bigPicture(thumbnail)
                    .bigLargeIcon(null as Bitmap?)
                    .setBigContentTitle(titleText)
                    .setSummaryText(contentText)
            )
        }

        safeNotify(context, notificationId, builder.build())
    }

    fun buildProgressNotification(
        context: Context,
        displayName: String,
        targetMb: Double,
        progress: Int,
        workId: UUID,
        thumbnail: Bitmap? = null,
    ): Notification {
        ensureChannels(context)

        val clampedProgress = progress.coerceIn(0, 100)
        val indeterminate = progress <= 0
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val cancelIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_CANCEL_WORK
            putExtra(NotificationActionReceiver.EXTRA_WORK_ID, workId.toString())
        }
        val cancelPendingIntent = PendingIntent.getBroadcast(
            context,
            workId.hashCode(),
            cancelIntent,
            pendingFlags,
        )

        val statusText = if (indeterminate) {
            "$displayName • Preparing..."
        } else {
            "$displayName • $clampedProgress%"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_compress)
            .setContentTitle("Compressing (<${Formatters.formatMbLabel(targetMb)})")
            .setContentText(statusText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, clampedProgress, indeterminate)
            .addAction(0, "Cancel", cancelPendingIntent)

        if (thumbnail != null) {
            builder.setLargeIcon(thumbnail)
        }

        return builder.build()
    }

    fun completeNotificationId(outputUri: Uri): Int {
        return COMPLETE_ID_BASE + (abs(outputUri.toString().hashCode()) % 10_000)
    }

    fun dismissCompletionNotification(context: Context, outputUri: Uri) {
        dismissNotification(context, completeNotificationId(outputUri))
    }

    fun showCompressionComplete(
        context: Context,
        originalName: String,
        outputName: String,
        outputUri: Uri,
        originalSizeBytes: Long,
        compressedSizeBytes: Long,
        autoDeleteMinutes: Long? = null,
    ) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val notificationId = completeNotificationId(outputUri)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(outputUri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            notificationId * 10 + 1,
            viewIntent,
            pendingFlags,
        )

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, outputUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val shareChooserIntent = Intent.createChooser(shareIntent, "Share compressed video").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val sharePendingIntent = PendingIntent.getActivity(
            context,
            notificationId * 10 + 2,
            shareChooserIntent,
            pendingFlags,
        )

        val openPendingIntent = PendingIntent.getActivity(
            context,
            notificationId * 10 + 3,
            viewIntent,
            pendingFlags,
        )

        val thumbnail = VideoThumbnailLoader.loadNotificationThumbnail(context, outputUri)
        val autoDeleteSuffix = autoDeleteMinutes?.let { " • Auto-deletes in $it min" } ?: ""
        val bodyText = "$outputName (was ${Formatters.formatBytes(originalSizeBytes)})$autoDeleteSuffix"
        val builder = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_stat_compress)
            .setContentTitle("Compressed to ${Formatters.formatBytes(compressedSizeBytes)}")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(contentPendingIntent)
            .addAction(0, "Share", sharePendingIntent)
            .addAction(0, "Go to video", openPendingIntent)

        if (thumbnail != null) {
            builder.setLargeIcon(thumbnail)
        }

        safeNotify(context, notificationId, builder.build())
    }

    fun showCompressionFailed(context: Context, displayName: String, errorMessage: String) {
        ensureChannels(context)
        if (!hasNotificationPermission(context)) return

        val notificationId = FAILED_ID_BASE + (abs(displayName.hashCode()) % 10_000)
        val bodyText = "$displayName: $errorMessage"

        val notification = NotificationCompat.Builder(context, CHANNEL_COMPLETE)
            .setSmallIcon(R.drawable.ic_stat_compress)
            .setContentTitle("Compression failed")
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        safeNotify(context, notificationId, notification)
    }

    fun dismissNotification(context: Context, notificationId: Int) {
        if (notificationId != -1) {
            NotificationManagerCompat.from(context).cancel(notificationId)
        }
    }

    private fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun safeNotify(context: Context, notificationId: Int, notification: Notification) {
        if (!hasNotificationPermission(context)) return
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently; ignore gracefully.
        }
    }
}
