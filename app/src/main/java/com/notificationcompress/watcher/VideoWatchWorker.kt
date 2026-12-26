package com.notificationcompress.watcher

import android.content.Context
import android.provider.MediaStore
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.notificationcompress.data.AppPrefs
import com.notificationcompress.data.VideoRepository
import com.notificationcompress.notification.NotificationHelper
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

        if (prefs.lastSeenDateAddedSec == 0L) {
            val (latestId, latestDateAddedSec) = VideoRepository.getLatestVideoSnapshot(applicationContext)
            prefs.lastSeenVideoId = latestId
            prefs.lastSeenDateAddedSec = latestDateAddedSec
            scheduleWatcher(applicationContext)
            return Result.success()
        }

        val scan = VideoRepository.findNewVideos(
            context = applicationContext,
            afterDateAddedSec = prefs.lastSeenDateAddedSec,
            afterId = prefs.lastSeenVideoId,
        )

        var maxDateAddedSec = prefs.lastSeenDateAddedSec
        var maxVideoId = prefs.lastSeenVideoId
        val targetBytes = (prefs.defaultTargetMb * 1024.0 * 1024.0).toLong()

        for (video in scan.readyVideos) {
            if (video.dateAddedSec > maxDateAddedSec) {
                maxDateAddedSec = video.dateAddedSec
                maxVideoId = video.id
            } else if (video.dateAddedSec == maxDateAddedSec && video.id > maxVideoId) {
                maxVideoId = video.id
            }

            if (!prefs.isFolderWatched(video.relativePath)) {
                continue
            }

            if (prefs.onlyNotifyIfLargerThanTarget && video.sizeBytes <= targetBytes) {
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
            prefs.lastSeenDateAddedSec = maxDateAddedSec
            prefs.lastSeenVideoId = maxVideoId
        }

        val isFollowUp = inputData.getBoolean(KEY_IS_FOLLOWUP, false)
        if (scan.hasPendingVideos && !isFollowUp) {
            // Schedule at most one short follow-up; for long recordings, sleep until
            // MediaStore flips IS_PENDING=0 and fires ContentUriTrigger again.
            scheduleFollowUpCheck(applicationContext, 4L)
        }

        scheduleWatcher(
            context = applicationContext,
            replaceExisting = !isFollowUp,
        )
        return Result.success()
    }

    companion object {
        const val UNIQUE_WATCH_WORK = "video_media_watcher"
        const val UNIQUE_FOLLOWUP_WORK = "video_media_followup"
        private const val KEY_IS_FOLLOWUP = "is_followup"

        fun scheduleWatcher(context: Context, replaceExisting: Boolean = true) {
            val constraints = Constraints.Builder()
                .addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
                .setTriggerContentUpdateDelay(3, TimeUnit.SECONDS)
                .setTriggerContentMaxDelay(6, TimeUnit.SECONDS)
                .build()

            val request = OneTimeWorkRequestBuilder<VideoWatchWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WATCH_WORK,
                if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                request,
            )
        }

        fun cancelWatcher(context: Context) {
            val workManager = WorkManager.getInstance(context)
            workManager.cancelUniqueWork(UNIQUE_WATCH_WORK)
            workManager.cancelUniqueWork(UNIQUE_FOLLOWUP_WORK)
        }

        fun scheduleFollowUpCheck(context: Context, delaySeconds: Long = 4L) {
            val request = OneTimeWorkRequestBuilder<VideoWatchWorker>()
                .setInitialDelay(delaySeconds, TimeUnit.SECONDS)
                .setInputData(workDataOf(KEY_IS_FOLLOWUP to true))
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_FOLLOWUP_WORK,
                ExistingWorkPolicy.REPLACE,
                request,
            )
        }

        fun triggerImmediateCheck(context: Context) {
            val request = OneTimeWorkRequestBuilder<VideoWatchWorker>()
                .setInputData(workDataOf(KEY_IS_FOLLOWUP to true))
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
