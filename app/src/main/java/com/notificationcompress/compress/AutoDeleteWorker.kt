package com.notificationcompress.compress

import android.content.Context
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.notificationcompress.data.AppPrefs
import com.notificationcompress.data.DeleteCompressedResult
import com.notificationcompress.data.VideoRepository
import com.notificationcompress.model.PendingAutoDelete
import com.notificationcompress.notification.NotificationHelper
import java.util.concurrent.TimeUnit

data class AutoDeletePartition(
    val dueNow: List<PendingAutoDelete>,
    val upcoming: List<PendingAutoDelete>,
)

class AutoDeleteWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val prefs = AppPrefs(applicationContext)
        if (!prefs.autoDeleteCompressedAfter10Min) {
            prefs.clearPendingAutoDeletes()
            prefs.clearPendingAutoDeleteFromHistory()
            return Result.success()
        }

        val nowMs = System.currentTimeMillis()
        val pending = prefs.getPendingAutoDeletes()
        if (pending.isEmpty()) {
            return Result.success()
        }

        val partition = partitionPending(pending, nowMs)
        for (item in partition.dueNow) {
            val uri = Uri.parse(item.outputUri)
            when (VideoRepository.deleteCompressedVideo(applicationContext, uri)) {
                DeleteCompressedResult.DELETED,
                DeleteCompressedResult.ALREADY_GONE -> {
                    NotificationHelper.dismissCompletionNotification(applicationContext, uri)
                    prefs.markHistoryEntryDeleted(item.id, item.outputUri, nowMs)
                }
                DeleteCompressedResult.FAILED -> {
                    prefs.clearAutoDeleteForHistoryEntry(item.id)
                }
            }
            prefs.removePendingAutoDelete(item.id)
        }

        val currentEntryId = inputData.getString(KEY_ENTRY_ID)
        for (upcoming in partition.upcoming) {
            val delayMs = remainingDelayMs(upcoming.deleteAtMs, nowMs)
            val policy = if (upcoming.id == currentEntryId) {
                ExistingWorkPolicy.APPEND_OR_REPLACE
            } else {
                ExistingWorkPolicy.KEEP
            }
            enqueueUnique(
                context = applicationContext,
                entryId = upcoming.id,
                delayMs = delayMs,
                policy = policy,
            )
        }

        return Result.success()
    }

    companion object {
        const val WORK_TAG = "auto_delete_compressed"
        private const val WORK_NAME_PREFIX = "auto_delete_"
        private const val SWEEP_WORK_NAME = "auto_delete_sweep"
        private const val KEY_ENTRY_ID = "entry_id"

        /** Grace window so slightly early WorkManager wakeups delete right away instead of rescheduling. */
        const val DUE_GRACE_MS = 15_000L

        fun computeDeleteAtMs(
            completedAtMs: Long,
            delayMs: Long = AppPrefs.AUTO_DELETE_DELAY_MS,
        ): Long = completedAtMs + delayMs

        fun remainingDelayMs(deleteAtMs: Long, nowMs: Long): Long {
            return (deleteAtMs - nowMs).coerceAtLeast(0L)
        }

        fun partitionPending(
            items: List<PendingAutoDelete>,
            nowMs: Long,
            graceMs: Long = DUE_GRACE_MS,
        ): AutoDeletePartition {
            val dueNow = mutableListOf<PendingAutoDelete>()
            val upcoming = mutableListOf<PendingAutoDelete>()
            for (item in items) {
                if (item.deleteAtMs <= nowMs + graceMs) {
                    dueNow.add(item)
                } else {
                    upcoming.add(item)
                }
            }
            return AutoDeletePartition(dueNow = dueNow, upcoming = upcoming)
        }

        fun schedule(
            context: Context,
            entryId: String,
            delayMs: Long = AppPrefs.AUTO_DELETE_DELAY_MS,
        ) {
            enqueueUnique(
                context = context,
                entryId = entryId,
                delayMs = delayMs.coerceAtLeast(0L),
                policy = ExistingWorkPolicy.REPLACE,
            )
        }

        fun reconcilePendingDeletions(context: Context) {
            val appContext = context.applicationContext
            val prefs = AppPrefs(appContext)
            val pending = prefs.getPendingAutoDeletes()

            if (!prefs.autoDeleteCompressedAfter10Min) {
                if (pending.isNotEmpty()) {
                    cancelAll(appContext)
                }
                return
            }

            if (pending.isEmpty()) return

            val nowMs = System.currentTimeMillis()
            val partition = partitionPending(pending, nowMs)

            if (partition.dueNow.isNotEmpty()) {
                val sweepRequest = OneTimeWorkRequestBuilder<AutoDeleteWorker>()
                    .addTag(WORK_TAG)
                    .build()
                WorkManager.getInstance(appContext).enqueueUniqueWork(
                    SWEEP_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    sweepRequest,
                )
            }

            for (upcoming in partition.upcoming) {
                enqueueUnique(
                    context = appContext,
                    entryId = upcoming.id,
                    delayMs = remainingDelayMs(upcoming.deleteAtMs, nowMs),
                    policy = ExistingWorkPolicy.KEEP,
                )
            }
        }

        fun cancelForEntry(context: Context, entryId: String) {
            val appContext = context.applicationContext
            WorkManager.getInstance(appContext).cancelUniqueWork("$WORK_NAME_PREFIX$entryId")
            val prefs = AppPrefs(appContext)
            prefs.removePendingAutoDelete(entryId)
            prefs.clearAutoDeleteForHistoryEntry(entryId)
        }

        fun cancelAll(context: Context) {
            val appContext = context.applicationContext
            WorkManager.getInstance(appContext).cancelAllWorkByTag(WORK_TAG)
            val prefs = AppPrefs(appContext)
            prefs.clearPendingAutoDeletes()
            prefs.clearPendingAutoDeleteFromHistory()
        }

        private fun enqueueUnique(
            context: Context,
            entryId: String,
            delayMs: Long,
            policy: ExistingWorkPolicy,
        ) {
            val request = OneTimeWorkRequestBuilder<AutoDeleteWorker>()
                .setInitialDelay(delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_ENTRY_ID to entryId))
                .addTag(WORK_TAG)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                "$WORK_NAME_PREFIX$entryId",
                policy,
                request,
            )
        }
    }
}
