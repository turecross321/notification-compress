package com.notificationcompress.watcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.notificationcompress.compress.AutoDeleteWorker
import com.notificationcompress.data.AppPrefs

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            if (AppPrefs(context).watchEnabled) {
                VideoWatchWorker.scheduleWatcher(context, replaceExisting = true)
            }
            AutoDeleteWorker.reconcilePendingDeletions(context)
        }
    }
}
