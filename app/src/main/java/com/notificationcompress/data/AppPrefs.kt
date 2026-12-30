package com.notificationcompress.data

import android.content.Context
import android.content.SharedPreferences
import com.notificationcompress.model.CompressionHistoryEntry
import com.notificationcompress.model.PendingAutoDelete
import org.json.JSONArray
import org.json.JSONObject

class AppPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var watchEnabled: Boolean
        get() = prefs.getBoolean(KEY_WATCH_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_WATCH_ENABLED, value).apply()

    var defaultTargetMb: Double
        get() = prefs.getFloat(KEY_DEFAULT_TARGET_MB, 20f).toDouble()
        set(value) = prefs.edit().putFloat(KEY_DEFAULT_TARGET_MB, value.toFloat()).apply()

    var onlyNotifyIfLargerThanTarget: Boolean
        get() = prefs.getBoolean(KEY_ONLY_NOTIFY_IF_LARGER, false)
        set(value) = prefs.edit().putBoolean(KEY_ONLY_NOTIFY_IF_LARGER, value).apply()

    var autoDeleteCompressedAfter10Min: Boolean
        get() = prefs.getBoolean(KEY_AUTO_DELETE_AFTER_10_MIN, false)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_DELETE_AFTER_10_MIN, value).apply()

    var watchAllFolders: Boolean
        get() = prefs.getBoolean(KEY_WATCH_ALL_FOLDERS, false)
        set(value) = prefs.edit().putBoolean(KEY_WATCH_ALL_FOLDERS, value).apply()

    var watchedFolders: Set<String>
        get() {
            val saved = prefs.getStringSet(KEY_WATCHED_FOLDERS, null)
            return if (saved == null) {
                DEFAULT_WATCHED_FOLDERS
            } else {
                saved.map { normalizeFolderPath(it) }.filter { it.isNotBlank() }.toSet()
            }
        }
        set(value) {
            val cleaned = value.map { normalizeFolderPath(it) }.filter { it.isNotBlank() }.toSet()
            prefs.edit().putStringSet(KEY_WATCHED_FOLDERS, cleaned).apply()
        }

    fun isFolderWatched(relativePath: String): Boolean {
        if (watchAllFolders) return true
        val normalized = normalizeFolderPath(relativePath)
        if (normalized.isBlank()) return true
        val selected = watchedFolders
        if (selected.isEmpty()) return false
        return selected.any { folder ->
            val target = normalizeFolderPath(folder)
            normalized.equals(target, ignoreCase = true) ||
                normalized.startsWith("$target/", ignoreCase = true)
        }
    }

    var lastSeenVideoId: Long
        get() = prefs.getLong(KEY_LAST_SEEN_VIDEO_ID, -1L)
        set(value) = prefs.edit().putLong(KEY_LAST_SEEN_VIDEO_ID, value).apply()

    var lastSeenDateAddedSec: Long
        get() = prefs.getLong(KEY_LAST_SEEN_DATE_ADDED, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_SEEN_DATE_ADDED, value).apply()

    fun isVideoNotified(videoId: Long): Boolean {
        val set = prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()) ?: emptySet()
        return set.contains(videoId.toString())
    }

    fun markVideoNotified(videoId: Long) {
        val current = (prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()) ?: emptySet()).toMutableList()
        val idStr = videoId.toString()
        if (!current.contains(idStr)) {
            current.add(idStr)
        }
        val trimmed = if (current.size > 100) current.takeLast(100) else current
        prefs.edit().putStringSet(KEY_NOTIFIED_IDS, trimmed.toSet()).apply()
    }

    fun addOwnOutputName(displayName: String) {
        val current = (prefs.getStringSet(KEY_OWN_OUTPUT_NAMES, emptySet()) ?: emptySet()).toMutableList()
        if (!current.contains(displayName)) {
            current.add(displayName)
        }
        val trimmed = if (current.size > 100) current.takeLast(100) else current
        prefs.edit().putStringSet(KEY_OWN_OUTPUT_NAMES, trimmed.toSet()).apply()
    }

    fun isOwnOutput(displayName: String, relativePath: String): Boolean {
        if (relativePath.contains(OUTPUT_SUBDIR, ignoreCase = true)) return true
        val set = prefs.getStringSet(KEY_OWN_OUTPUT_NAMES, emptySet()) ?: emptySet()
        return set.contains(displayName)
    }

    fun getHistory(): List<CompressionHistoryEntry> {
        val raw = prefs.getString(KEY_HISTORY_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    add(
                        CompressionHistoryEntry(
                            id = obj.optString("id"),
                            originalName = obj.optString("originalName"),
                            outputName = obj.optString("outputName"),
                            outputUri = obj.optString("outputUri"),
                            originalSizeBytes = obj.optLong("originalSizeBytes"),
                            compressedSizeBytes = obj.optLong("compressedSizeBytes"),
                            targetMb = obj.optDouble("targetMb", 20.0),
                            timestampMs = obj.optLong("timestampMs"),
                            autoDeleteAtMs = obj.optLong("autoDeleteAtMs", -1L).takeIf { it > 0L },
                            deletedAtMs = obj.optLong("deletedAtMs", -1L).takeIf { it > 0L },
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addHistoryEntry(entry: CompressionHistoryEntry) {
        val list = getHistory().toMutableList()
        list.add(0, entry)
        saveHistory(list.take(30))
    }

    fun markHistoryEntryDeleted(entryId: String, outputUri: String, deletedAtMs: Long) {
        val updated = getHistory().map { item ->
            if (item.id == entryId || (outputUri.isNotBlank() && item.outputUri == outputUri)) {
                item.copy(autoDeleteAtMs = null, deletedAtMs = deletedAtMs)
            } else {
                item
            }
        }
        saveHistory(updated)
    }

    fun clearAutoDeleteForHistoryEntry(entryId: String) {
        val updated = getHistory().map { item ->
            if (item.id == entryId) {
                item.copy(autoDeleteAtMs = null)
            } else {
                item
            }
        }
        saveHistory(updated)
    }

    fun clearPendingAutoDeleteFromHistory() {
        val updated = getHistory().map { item ->
            if (item.deletedAtMs == null && item.autoDeleteAtMs != null) {
                item.copy(autoDeleteAtMs = null)
            } else {
                item
            }
        }
        saveHistory(updated)
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY_JSON).apply()
    }

    fun getPendingAutoDeletes(): List<PendingAutoDelete> {
        val raw = prefs.getString(KEY_PENDING_AUTO_DELETES_JSON, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val id = obj.optString("id")
                    val outputUri = obj.optString("outputUri")
                    val deleteAtMs = obj.optLong("deleteAtMs", 0L)
                    if (id.isNotBlank() && outputUri.isNotBlank() && deleteAtMs > 0L) {
                        add(
                            PendingAutoDelete(
                                id = id,
                                outputUri = outputUri,
                                outputName = obj.optString("outputName"),
                                deleteAtMs = deleteAtMs,
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addPendingAutoDelete(item: PendingAutoDelete) {
        val list = getPendingAutoDeletes().filterNot { it.id == item.id }.toMutableList()
        list.add(item)
        savePendingAutoDeletes(list)
    }

    fun removePendingAutoDelete(entryId: String) {
        val list = getPendingAutoDeletes().filterNot { it.id == entryId }
        savePendingAutoDeletes(list)
    }

    fun clearPendingAutoDeletes() {
        prefs.edit().remove(KEY_PENDING_AUTO_DELETES_JSON).apply()
    }

    private fun saveHistory(entries: List<CompressionHistoryEntry>) {
        val arr = JSONArray()
        entries.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("originalName", item.originalName)
                    put("outputName", item.outputName)
                    put("outputUri", item.outputUri)
                    put("originalSizeBytes", item.originalSizeBytes)
                    put("compressedSizeBytes", item.compressedSizeBytes)
                    put("targetMb", item.targetMb)
                    put("timestampMs", item.timestampMs)
                    item.autoDeleteAtMs?.let { put("autoDeleteAtMs", it) }
                    item.deletedAtMs?.let { put("deletedAtMs", it) }
                }
            )
        }
        prefs.edit().putString(KEY_HISTORY_JSON, arr.toString()).apply()
    }

    private fun savePendingAutoDeletes(items: List<PendingAutoDelete>) {
        if (items.isEmpty()) {
            prefs.edit().remove(KEY_PENDING_AUTO_DELETES_JSON).apply()
            return
        }
        val arr = JSONArray()
        items.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("outputUri", item.outputUri)
                    put("outputName", item.outputName)
                    put("deleteAtMs", item.deleteAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_PENDING_AUTO_DELETES_JSON, arr.toString()).apply()
    }

    companion object {
        const val OUTPUT_SUBDIR = "NotificationCompress"
        const val AUTO_DELETE_DELAY_MINUTES = 10L
        const val AUTO_DELETE_DELAY_MS = AUTO_DELETE_DELAY_MINUTES * 60L * 1000L
        val DEFAULT_WATCHED_FOLDERS: Set<String> = setOf(
            "DCIM/Camera",
            "DCIM/Screen recordings",
            "Movies/Screen recordings",
            "Movies/ScreenRecords",
            "Pictures/Screenshots",
            "Recordings",
        )

        fun normalizeFolderPath(path: String): String {
            return path.trim()
                .replace('\\', '/')
                .replace(Regex("/+"), "/")
                .trim('/')
        }

        private const val PREFS_NAME = "notification_compress_prefs"
        private const val KEY_WATCH_ENABLED = "watch_enabled"
        private const val KEY_DEFAULT_TARGET_MB = "default_target_mb"
        private const val KEY_ONLY_NOTIFY_IF_LARGER = "only_notify_if_larger"
        private const val KEY_AUTO_DELETE_AFTER_10_MIN = "auto_delete_after_10_min"
        private const val KEY_WATCH_ALL_FOLDERS = "watch_all_folders"
        private const val KEY_WATCHED_FOLDERS = "watched_folders"
        private const val KEY_LAST_SEEN_VIDEO_ID = "last_seen_video_id"
        private const val KEY_LAST_SEEN_DATE_ADDED = "last_seen_date_added"
        private const val KEY_NOTIFIED_IDS = "notified_ids"
        private const val KEY_OWN_OUTPUT_NAMES = "own_output_names"
        private const val KEY_HISTORY_JSON = "history_json"
        private const val KEY_PENDING_AUTO_DELETES_JSON = "pending_auto_deletes_json"
    }
}
