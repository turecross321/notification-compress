package com.notificationcompress.compress

import android.content.Context
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.notificationcompress.data.AppPrefs
import com.notificationcompress.data.VideoThumbnailLoader
import com.notificationcompress.model.CompressionHistoryEntry
import com.notificationcompress.model.PendingAutoDelete
import com.notificationcompress.notification.NotificationHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

class VideoCompressWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val displayName = inputData.getString(KEY_DISPLAY_NAME) ?: "Video"
        val targetMb = inputData.getDouble(KEY_TARGET_MB, AppPrefs(applicationContext).defaultTargetMb)
        NotificationHelper.ensureChannels(applicationContext)
        return createForegroundInfo(displayName, targetMb, 0)
    }

    override suspend fun doWork(): Result {
        val uriString = inputData.getString(KEY_VIDEO_URI)
        val displayName = inputData.getString(KEY_DISPLAY_NAME) ?: "video.mp4"
        val originalSizeBytes = inputData.getLong(KEY_ORIGINAL_SIZE, 0L)
        val targetMb = inputData.getDouble(KEY_TARGET_MB, AppPrefs(applicationContext).defaultTargetMb)

        if (uriString.isNullOrBlank()) {
            return Result.failure(workDataOf(KEY_STATUS_TEXT to "Missing video URI"))
        }

        val videoUri = Uri.parse(uriString)
        NotificationHelper.ensureChannels(applicationContext)

        val thumbnail = withContext(Dispatchers.IO) {
            VideoThumbnailLoader.loadNotificationThumbnail(applicationContext, videoUri)
        }

        try {
            setForeground(createForegroundInfo(displayName, targetMb, 0, thumbnail))
        } catch (_: Exception) {
            // Continue even if foreground service promotion is restricted
        }

        setProgress(
            workDataOf(
                KEY_VIDEO_URI to uriString,
                KEY_PROGRESS to 0,
                KEY_STATUS_TEXT to "Preparing compression...",
                KEY_DISPLAY_NAME to displayName,
                KEY_TARGET_MB to targetMb,
            )
        )

        var lastProgress = -1

        return try {
            val outcome = VideoCompressor.compressToTarget(
                context = applicationContext,
                inputUri = videoUri,
                originalDisplayName = displayName,
                originalSizeBytes = originalSizeBytes,
                targetMb = targetMb,
                onProgress = { progress ->
                    if (progress != lastProgress) {
                        lastProgress = progress
                        setProgressAsync(
                            workDataOf(
                                KEY_VIDEO_URI to uriString,
                                KEY_PROGRESS to progress,
                                KEY_STATUS_TEXT to "Compressing... $progress%",
                                KEY_DISPLAY_NAME to displayName,
                                KEY_TARGET_MB to targetMb,
                            )
                        )
                        try {
                            setForegroundAsync(createForegroundInfo(displayName, targetMb, progress, thumbnail))
                        } catch (_: Exception) {
                        }
                    }
                },
            )

            val prefs = AppPrefs(applicationContext)
            val completedAtMs = System.currentTimeMillis()
            val entryId = id.toString()
            val autoDeleteAtMs = if (prefs.autoDeleteCompressedAfter10Min) {
                AutoDeleteWorker.computeDeleteAtMs(completedAtMs)
            } else {
                null
            }

            prefs.addHistoryEntry(
                CompressionHistoryEntry(
                    id = entryId,
                    originalName = displayName,
                    outputName = outcome.outputName,
                    outputUri = outcome.outputUri.toString(),
                    originalSizeBytes = outcome.originalSizeBytes,
                    compressedSizeBytes = outcome.compressedSizeBytes,
                    targetMb = targetMb,
                    timestampMs = completedAtMs,
                    autoDeleteAtMs = autoDeleteAtMs,
                )
            )

            if (autoDeleteAtMs != null) {
                prefs.addPendingAutoDelete(
                    PendingAutoDelete(
                        id = entryId,
                        outputUri = outcome.outputUri.toString(),
                        outputName = outcome.outputName,
                        deleteAtMs = autoDeleteAtMs,
                    )
                )
                AutoDeleteWorker.schedule(
                    context = applicationContext,
                    entryId = entryId,
                    delayMs = AppPrefs.AUTO_DELETE_DELAY_MS,
                )
            }

            NotificationHelper.showCompressionComplete(
                context = applicationContext,
                originalName = displayName,
                outputName = outcome.outputName,
                outputUri = outcome.outputUri,
                originalSizeBytes = outcome.originalSizeBytes,
                compressedSizeBytes = outcome.compressedSizeBytes,
                autoDeleteMinutes = if (autoDeleteAtMs != null) {
                    AppPrefs.AUTO_DELETE_DELAY_MINUTES
                } else {
                    null
                },
            )

            Result.success(
                workDataOf(
                    KEY_OUTPUT_URI to outcome.outputUri.toString(),
                    KEY_OUTPUT_NAME to outcome.outputName,
                    KEY_COMPRESSED_SIZE to outcome.compressedSizeBytes,
                    KEY_ORIGINAL_SIZE to outcome.originalSizeBytes,
                    KEY_PROGRESS to 100,
                    KEY_STATUS_TEXT to "Completed",
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val errorMessage = e.localizedMessage?.takeIf { it.isNotBlank() }
                ?: e.message?.takeIf { it.isNotBlank() }
                ?: "Compression failed"

            NotificationHelper.showCompressionFailed(
                context = applicationContext,
                displayName = displayName,
                errorMessage = errorMessage,
            )

            Result.failure(
                workDataOf(
                    KEY_STATUS_TEXT to errorMessage,
                    KEY_DISPLAY_NAME to displayName,
                )
            )
        }
    }

    private fun createForegroundInfo(
        displayName: String,
        targetMb: Double,
        progress: Int,
        thumbnail: Bitmap? = null,
    ): ForegroundInfo {
        val notification = NotificationHelper.buildProgressNotification(
            context = applicationContext,
            displayName = displayName,
            targetMb = targetMb,
            progress = progress,
            workId = id,
            thumbnail = thumbnail,
        )
        val notificationId = NOTIFICATION_ID_BASE + (id.hashCode() and 0x7FFF)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        private const val NOTIFICATION_ID_BASE = 20_000

        const val WORK_TAG = "video_compress"
        const val KEY_VIDEO_URI = "video_uri"
        const val KEY_DISPLAY_NAME = "display_name"
        const val KEY_TARGET_MB = "target_mb"
        const val KEY_ORIGINAL_SIZE = "original_size"
        const val KEY_PROGRESS = "progress"
        const val KEY_STATUS_TEXT = "status_text"
        const val KEY_OUTPUT_URI = "output_uri"
        const val KEY_OUTPUT_NAME = "output_name"
        const val KEY_COMPRESSED_SIZE = "compressed_size"

        fun enqueue(
            context: Context,
            videoUri: Uri,
            displayName: String,
            originalSizeBytes: Long,
            targetMb: Double,
        ): UUID {
            val inputData = workDataOf(
                KEY_VIDEO_URI to videoUri.toString(),
                KEY_DISPLAY_NAME to displayName,
                KEY_ORIGINAL_SIZE to originalSizeBytes,
                KEY_TARGET_MB to targetMb,
            )

            val request = OneTimeWorkRequestBuilder<VideoCompressWorker>()
                .setInputData(inputData)
                .addTag(WORK_TAG)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueue(request)
            return request.id
        }
    }
}
