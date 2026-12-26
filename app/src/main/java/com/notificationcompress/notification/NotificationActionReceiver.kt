package com.notificationcompress.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.WorkManager
import com.notificationcompress.compress.VideoCompressWorker
import java.util.UUID

class NotificationActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            ACTION_COMPRESS_DEFAULT -> {
                val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                if (notificationId != -1) {
                    NotificationHelper.dismissNotification(context, notificationId)
                }

                val uriString = intent.getStringExtra(EXTRA_VIDEO_URI) ?: return
                val videoUri = Uri.parse(uriString)
                val displayName = intent.getStringExtra(EXTRA_DISPLAY_NAME) ?: "video.mp4"
                val originalSizeBytes = intent.getLongExtra(EXTRA_ORIGINAL_SIZE_BYTES, 0L)
                val targetMb = intent.getDoubleExtra(EXTRA_TARGET_MB, 20.0)

                VideoCompressWorker.enqueue(
                    context = context,
                    videoUri = videoUri,
                    displayName = displayName,
                    originalSizeBytes = originalSizeBytes,
                    targetMb = targetMb,
                )
            }

            ACTION_DISMISS -> {
                val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, -1)
                if (notificationId != -1) {
                    NotificationHelper.dismissNotification(context, notificationId)
                }
            }

            ACTION_CANCEL_WORK -> {
                val workIdStr = intent.getStringExtra(EXTRA_WORK_ID) ?: return
                try {
                    val workId = UUID.fromString(workIdStr)
                    WorkManager.getInstance(context).cancelWorkById(workId)
                } catch (_: IllegalArgumentException) {
                    // Ignore malformed work ID.
                }
            }
        }
    }

    companion object {
        const val ACTION_COMPRESS_DEFAULT = "com.notificationcompress.action.COMPRESS_DEFAULT"
        const val ACTION_DISMISS = "com.notificationcompress.action.DISMISS"
        const val ACTION_CANCEL_WORK = "com.notificationcompress.action.CANCEL_WORK"

        const val EXTRA_VIDEO_URI = "extra_video_uri"
        const val EXTRA_DISPLAY_NAME = "extra_display_name"
        const val EXTRA_ORIGINAL_SIZE_BYTES = "extra_original_size_bytes"
        const val EXTRA_TARGET_MB = "extra_target_mb"
        const val EXTRA_NOTIFICATION_ID = NotificationHelper.EXTRA_NOTIFICATION_ID
        const val EXTRA_WORK_ID = "extra_work_id"
    }
}
