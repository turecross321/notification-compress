package com.notificationcompress.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import com.notificationcompress.model.VideoItem
import java.io.File

enum class DeleteCompressedResult {
    DELETED,
    ALREADY_GONE,
    FAILED,
}

data class NewVideoScanResult(
    val readyVideos: List<VideoItem>,
    val hasPendingVideos: Boolean,
    val earliestPendingDateAddedSec: Long? = null,
)

data class WatermarkPosition(
    val dateAddedSec: Long,
    val videoId: Long,
)

object VideoRepository {

    fun hasVideoPermission(context: Context): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun getRecentVideos(context: Context, limit: Int = 30): List<VideoItem> {
        if (!hasVideoPermission(context) || limit <= 0) return emptyList()

        val prefs = AppPrefs(context)
        val projection = buildVideoProjection()
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media._ID} DESC"

        val results = mutableListOf<VideoItem>()
        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                } else {
                    -1
                }
                val isPendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.IS_PENDING)
                } else {
                    -1
                }
                @Suppress("DEPRECATION")
                val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                } else {
                    -1
                }

                while (cursor.moveToNext() && results.size < limit) {
                    if (isPendingCol >= 0 && cursor.getInt(isPendingCol) == 1) continue

                    val sizeBytes = cursor.getLong(sizeCol)
                    if (sizeBytes <= 0L) continue

                    val id = cursor.getLong(idCol)
                    val displayName = cursor.getString(nameCol) ?: "video_$id.mp4"
                    val relativePath = when {
                        relPathCol >= 0 -> cursor.getString(relPathCol).orEmpty()
                        dataCol >= 0 -> cursor.getString(dataCol)?.substringBeforeLast('/', "").orEmpty()
                        else -> ""
                    }

                    if (prefs.isOwnOutput(displayName, relativePath)) continue

                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    results.add(
                        VideoItem(
                            id = id,
                            uri = uri,
                            displayName = displayName,
                            sizeBytes = sizeBytes,
                            durationMs = cursor.getLong(durationCol),
                            dateAddedSec = cursor.getLong(dateAddedCol),
                            relativePath = relativePath,
                            width = if (widthCol >= 0) cursor.getInt(widthCol) else 0,
                            height = if (heightCol >= 0) cursor.getInt(heightCol) else 0,
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return results
    }

    fun getLatestVideoSnapshot(context: Context): Pair<Long, Long> {
        val fallback = Pair(-1L, System.currentTimeMillis() / 1000L)
        if (!hasVideoPermission(context)) return fallback

        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DATE_ADDED,
                MediaStore.Video.Media.IS_PENDING,
            )
        } else {
            arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DATE_ADDED,
            )
        }
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} DESC, ${MediaStore.Video.Media._ID} DESC"

        return try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val isPendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.IS_PENDING)
                } else {
                    -1
                }

                while (cursor.moveToNext()) {
                    if (isPendingCol >= 0 && cursor.getInt(isPendingCol) == 1) continue
                    return Pair(cursor.getLong(idCol), cursor.getLong(dateAddedCol))
                }
                fallback
            } ?: fallback
        } catch (_: Exception) {
            fallback
        }
    }

    fun findNewVideos(
        context: Context,
        afterDateAddedSec: Long,
        afterId: Long,
    ): NewVideoScanResult {
        if (!hasVideoPermission(context)) {
            return NewVideoScanResult(emptyList(), hasPendingVideos = false)
        }

        val prefs = AppPrefs(context)
        val projection = buildVideoProjection()
        val selection = "${MediaStore.Video.Media.DATE_ADDED} >= ?"
        val selectionArgs = arrayOf(afterDateAddedSec.toString())
        val sortOrder = "${MediaStore.Video.Media.DATE_ADDED} ASC, ${MediaStore.Video.Media._ID} ASC"

        val readyVideos = mutableListOf<VideoItem>()
        var hasPendingVideos = false
        var earliestPendingDateAddedSec: Long? = null

        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                val dateAddedCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                } else {
                    -1
                }
                val isPendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.IS_PENDING)
                } else {
                    -1
                }
                @Suppress("DEPRECATION")
                val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                } else {
                    -1
                }

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val dateAddedSec = cursor.getLong(dateAddedCol)

                    // Only include strictly newer videos (handles multiple videos in the same second)
                    val isNewer = dateAddedSec > afterDateAddedSec ||
                        (dateAddedSec == afterDateAddedSec && id > afterId)
                    if (!isNewer) continue

                    val displayName = cursor.getString(nameCol) ?: "video_$id.mp4"
                    val relativePath = when {
                        relPathCol >= 0 -> cursor.getString(relPathCol).orEmpty()
                        dataCol >= 0 -> cursor.getString(dataCol)?.substringBeforeLast('/', "").orEmpty()
                        else -> ""
                    }

                    if (prefs.isOwnOutput(displayName, relativePath)) continue
                    if (prefs.isVideoNotified(id)) continue

                    val isPending = isPendingCol >= 0 && cursor.getInt(isPendingCol) == 1
                    val sizeBytes = cursor.getLong(sizeCol)
                    if (isPending || sizeBytes <= 0L) {
                        hasPendingVideos = true
                        if (earliestPendingDateAddedSec == null || dateAddedSec < earliestPendingDateAddedSec) {
                            earliestPendingDateAddedSec = dateAddedSec
                        }
                        continue
                    }

                    val uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
                    readyVideos.add(
                        VideoItem(
                            id = id,
                            uri = uri,
                            displayName = displayName,
                            sizeBytes = sizeBytes,
                            durationMs = cursor.getLong(durationCol),
                            dateAddedSec = dateAddedSec,
                            relativePath = relativePath,
                            width = if (widthCol >= 0) cursor.getInt(widthCol) else 0,
                            height = if (heightCol >= 0) cursor.getInt(heightCol) else 0,
                        )
                    )
                }
            }
        } catch (_: Exception) {
            return NewVideoScanResult(emptyList(), hasPendingVideos = false)
        }

        return NewVideoScanResult(
            readyVideos = readyVideos,
            hasPendingVideos = hasPendingVideos,
            earliestPendingDateAddedSec = earliestPendingDateAddedSec,
        )
    }

    /**
     * Advances the last-seen watermark across [readyVideos] without jumping past an
     * earlier still-pending video (so a long recording that finishes after a short
     * video is never skipped).
     */
    fun computeNextWatermark(
        currentDateAddedSec: Long,
        currentVideoId: Long,
        readyVideos: List<VideoItem>,
        earliestPendingDateAddedSec: Long?,
    ): WatermarkPosition {
        return computeNextWatermarkFromPositions(
            currentDateAddedSec = currentDateAddedSec,
            currentVideoId = currentVideoId,
            readyPositions = readyVideos.map { WatermarkPosition(it.dateAddedSec, it.id) },
            earliestPendingDateAddedSec = earliestPendingDateAddedSec,
        )
    }

    internal fun computeNextWatermarkFromPositions(
        currentDateAddedSec: Long,
        currentVideoId: Long,
        readyPositions: List<WatermarkPosition>,
        earliestPendingDateAddedSec: Long?,
    ): WatermarkPosition {
        var maxDate = currentDateAddedSec
        var maxId = currentVideoId
        for (pos in readyPositions) {
            if (earliestPendingDateAddedSec != null && pos.dateAddedSec >= earliestPendingDateAddedSec) {
                continue
            }
            if (pos.dateAddedSec > maxDate) {
                maxDate = pos.dateAddedSec
                maxId = pos.videoId
            } else if (pos.dateAddedSec == maxDate && pos.videoId > maxId) {
                maxId = pos.videoId
            }
        }
        return WatermarkPosition(dateAddedSec = maxDate, videoId = maxId)
    }

    fun getVideoInfoFromUri(context: Context, uri: Uri): VideoItem? {
        var displayName: String? = null
        var sizeBytes = -1L
        var queried = false

        try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null,
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    queried = true
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {
            // Fall through to descriptor & MediaMetadataRetriever
        }

        if (sizeBytes <= 0L) {
            try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) {
                        sizeBytes = afd.length
                    }
                }
            } catch (_: Exception) {
                // Ignore
            }
        }

        var durationMs = 0L
        var width = 0
        var height = 0
        var metadataRead = false

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            metadataRead = true
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
        } catch (_: Exception) {
            // Ignore if metadata extraction fails
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore
            }
        }

        if (!queried && !metadataRead) return null

        val id = try {
            ContentUris.parseId(uri)
        } catch (_: Exception) {
            uri.lastPathSegment?.toLongOrNull() ?: uri.toString().hashCode().toLong()
        }

        val resolvedName = displayName?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "video.mp4"

        return VideoItem(
            id = id,
            uri = uri,
            displayName = resolvedName,
            sizeBytes = sizeBytes.coerceAtLeast(0L),
            durationMs = durationMs,
            dateAddedSec = System.currentTimeMillis() / 1000L,
            relativePath = "",
            width = width,
            height = height,
        )
    }

    fun getAvailableVideoFolders(context: Context): List<String> {
        val prefs = AppPrefs(context)
        val folders = linkedSetOf<String>()
        folders.addAll(AppPrefs.DEFAULT_WATCHED_FOLDERS)
        folders.addAll(prefs.watchedFolders)

        if (!hasVideoPermission(context)) {
            return folders.sortedWith(String.CASE_INSENSITIVE_ORDER)
        }

        val projection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            arrayOf(MediaStore.Video.Media.RELATIVE_PATH)
        } else {
            @Suppress("DEPRECATION")
            arrayOf(MediaStore.Video.Media.DATA)
        }

        try {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                null,
                null,
                null,
            )?.use { cursor ->
                val col = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Video.Media.DATA)
                }
                if (col >= 0) {
                    while (cursor.moveToNext()) {
                        val raw = cursor.getString(col).orEmpty()
                        val folder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            AppPrefs.normalizeFolderPath(raw)
                        } else {
                            AppPrefs.normalizeFolderPath(raw.substringBeforeLast('/', ""))
                        }
                        if (folder.isNotBlank() && !folder.contains(AppPrefs.OUTPUT_SUBDIR, ignoreCase = true)) {
                            folders.add(folder)
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Fall back to default + saved folders
        }

        return folders.sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    fun deleteCompressedVideo(context: Context, uri: Uri): DeleteCompressedResult {
        return try {
            when (uri.scheme) {
                "file" -> {
                    val path = uri.path ?: return DeleteCompressedResult.ALREADY_GONE
                    val file = File(path)
                    if (!file.exists()) {
                        DeleteCompressedResult.ALREADY_GONE
                    } else if (file.delete()) {
                        DeleteCompressedResult.DELETED
                    } else {
                        DeleteCompressedResult.FAILED
                    }
                }
                else -> {
                    var legacyFilePath: String? = null
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                        @Suppress("DEPRECATION")
                        val dataColName = MediaStore.Video.Media.DATA
                        try {
                            context.contentResolver.query(
                                uri,
                                arrayOf(dataColName),
                                null,
                                null,
                                null,
                            )?.use { cursor ->
                                if (cursor.moveToFirst()) {
                                    val idx = cursor.getColumnIndex(dataColName)
                                    if (idx >= 0) {
                                        legacyFilePath = cursor.getString(idx)
                                    }
                                }
                            }
                        } catch (_: Exception) {
                            // Best-effort lookup for pre-Q file cleanup
                        }
                    }

                    val deletedRows = context.contentResolver.delete(uri, null, null)

                    var legacyFileDeleted = false
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && !legacyFilePath.isNullOrBlank()) {
                        val file = File(legacyFilePath!!)
                        if (file.exists()) {
                            legacyFileDeleted = file.delete()
                        }
                    }

                    if (deletedRows > 0 || legacyFileDeleted) {
                        DeleteCompressedResult.DELETED
                    } else {
                        DeleteCompressedResult.ALREADY_GONE
                    }
                }
            }
        } catch (_: SecurityException) {
            DeleteCompressedResult.FAILED
        } catch (_: IllegalArgumentException) {
            DeleteCompressedResult.ALREADY_GONE
        } catch (_: Exception) {
            DeleteCompressedResult.FAILED
        }
    }

    private fun buildVideoProjection(): Array<String> {
        val cols = mutableListOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.WIDTH,
            MediaStore.Video.Media.HEIGHT,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            cols.add(MediaStore.Video.Media.RELATIVE_PATH)
            cols.add(MediaStore.Video.Media.IS_PENDING)
        } else {
            @Suppress("DEPRECATION")
            cols.add(MediaStore.Video.Media.DATA)
        }
        return cols.toTypedArray()
    }
}
