package com.notificationcompress

import android.app.Application
import com.notificationcompress.compress.AutoDeleteWorker
import com.notificationcompress.data.AppPrefs
import com.notificationcompress.data.VideoRepository
import com.notificationcompress.notification.NotificationHelper
import com.notificationcompress.watcher.VideoWatchWorker

class NotificationCompressApp : Application() {
    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)

        val prefs = AppPrefs(this)
        if (prefs.watchEnabled) {
            if (prefs.lastSeenDateAddedSec == 0L && VideoRepository.hasVideoPermission(this)) {
                val (latestId, latestDateAddedSec) = VideoRepository.getLatestVideoSnapshot(this)
                prefs.lastSeenVideoId = latestId
                prefs.lastSeenDateAddedSec = latestDateAddedSec
            }
            VideoWatchWorker.ensureWatcherArmed(this)
        }

        AutoDeleteWorker.reconcilePendingDeletions(this)
    }
}
