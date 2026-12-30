package com.notificationcompress.watcher

import android.content.Context
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.notificationcompress.data.AppPrefs
import com.notificationcompress.data.VideoRepository
import com.notificationcompress.notification.NotificationHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class VideoWatchWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val prefs = AppPrefs(applicationContext)
        if (!prefs.watchEnabled || !VideoRepository.hasVideoPermission(applicationContext)) {
            return Result.success()
        }

        val isFollowUp = inputData.getBoolean(KEY_IS_FOLLOWUP, false)
        val followUpAttempt = inputData.getInt(KEY_FOLLOWUP_ATTEMPT, 0)

        if (prefs.lastSeenDateAddedSec == 0L) {
            val (latestId, latestDateAddedSec) = VideoRepository.getLatestVideoSnapshot(applicationContext)
            prefs.lastSeenVideoId = latestId
            prefs.lastSeenDateAddedSec = latestDateAddedSec
            rearmAfterWork(isFollowUp)
            return Result.success()
        }

        val scan = VideoRepository.findNewVideos(
            context = applicationContext,
            afterDateAddedSec = prefs.lastSeenDateAddedSec,
            afterId = prefs.lastSeenVideoId,
        )

        val targetBytes = (prefs.defaultTargetMb * 1024.0 * 1024.0).toLong()

        for (video in scan.readyVideos) {
            if (!prefs.isFolderWatched(video.relativePath)) {
                prefs.markVideoNotified(video.id)
                continue
            }

            if (prefs.onlyNotifyIfLargerThanTarget && video.sizeBytes <= targetBytes) {
                prefs.markVideoNotified(video.id)
                continue
            }

            NotificationHelper.showNewVideoPrompt(
                context = applicationContext,
                video = video,
                defaultTargetMb = prefs.defaultTargetMb,
            )
            prefs.markVideoNotified(video.id)
        }

        if (scan.readyVideos.isNotEmpty()) {
            val nextWatermark = VideoRepository.computeNextWatermark(
                currentDateAddedSec = prefs.lastSeenDateAddedSec,
                currentVideoId = prefs.lastSeenVideoId,
                readyVideos = scan.readyVideos,
                earliestPendingDateAddedSec = scan.earliestPendingDateAddedSec,
            )
            prefs.lastSeenDateAddedSec = nextWatermark.dateAddedSec
            prefs.lastSeenVideoId = nextWatermark.videoId
        }

        if (scan.hasPendingVideos && followUpAttempt < FOLLOWUP_DELAYS_SEC.size) {
            // Poll briefly while a freshly started recording finalizes IS_PENDING=0,
            // while keeping the ContentUriTrigger watcher armed for longer recordings.
            scheduleFollowUpCheck(
                context = applicationContext,
                delaySeconds = FOLLOWUP_DELAYS_SEC[followUpAttempt],
                attempt = followUpAttempt + 1,
            )
        }

        rearmAfterWork(isFollowUp)
        return Result.success()
    }

    private suspend fun rearmAfterWork(isFollowUp: Boolean) {
        if (isFollowUp) {
            // Running under UNIQUE_FOLLOWUP_WORK or immediate check: make sure the
            // content-URI watcher exists without cancelling any active watcher.
            ensureWatcherArmed(applicationContext)
            return
        }

        // Running as UNIQUE_WATCH_WORK: chain the next watcher cleanly after this
        // worker returns Result.success(), avoiding ExistingWorkPolicy.REPLACE which
        // cancels the currently running worker.
        val workManager = WorkManager.getInstance(applicationContext)
        val hasPendingNext = withContext(Dispatchers.IO) {
            try {
                workManager.getWorkInfosForUniqueWork(UNIQUE_WATCH_WORK).get()
                    .any { it.id != id && (it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED) }
            } catch (_: Exception) {
                false
            }
        }
        if (!hasPendingNext) {
            workManager.enqueueUniqueWork(
                UNIQUE_WATCH_WORK,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                buildWatcherRequest(),
            )
        }
    }

    companion object {
        const val UNIQUE_WATCH_WORK = "video_media_watcher"
        const val UNIQUE_FOLLOWUP_WORK = "video_media_followup"
        private const val KEY_IS_FOLLOWUP = "is_followup"
        private const val KEY_FOLLOWUP_ATTEMPT = "followup_attempt"
        private val FOLLOWUP_DELAYS_SEC = longArrayOf(4L, 8L, 15L)

        private fun buildWatcherRequest(): OneTimeWorkRequest {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(2, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(4, TimeUnit.SECONDS)
                .build()

            return OneTimeWorkRequestBuilder<VideoWatchWorker>()
                .setConstraints(constraints)
                .build()
        }

        /**
         * Ensures the background MediaStore watcher is armed without cancelling any
         * triggered or running watcher (critical on cold process start).
         */
        fun ensureWatcherArmed(context: Context) {
            scheduleWatcher(context, replaceExisting = false)
        }

        fun scheduleWatcher(context: Context, replaceExisting: Boolean = false) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WATCH_WORK,
                if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                buildWatcherRequest(),
            )
        }

        fun cancelWatcher(context: Context) {
            val workManager = WorkManager.getInstance(context.applicationContext)
            workManager.cancelUniqueWork(UNIQUE_WATCH_WORK)
            workManager.cancelUniqueWork(UNIQUE_FOLLOWUP_WORK)
        }

        fun scheduleFollowUpCheck(
            context: Context,
            delaySeconds: Long = 4L,
            attempt: Int = 1,
        ) {
            val request = OneTimeWorkRequestBuilder<VideoWatchWorker>()
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setInputData(
                    workDataOf(
                        KEY_IS_FOLLOWUP to true,
                        KEY_FOLLOWUP_ATTEMPT to attempt,
                    )
                )
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_FOLLOWUP_WORK,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        fun triggerImmediateCheck(context: Context) {
            val request = OneTimeWorkRequestBuilder<VideoWatchWorker>()
                .setInputData(
                    workDataOf(
                        KEY_IS_FOLLOWUP to true,
                        KEY_FOLLOWUP_ATTEMPT to 0,
                    )
                )
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_FOLLOWUP_WORK,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
