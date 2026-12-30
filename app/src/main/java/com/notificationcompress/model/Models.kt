package com.notificationcompress.model

import android.net.Uri
import java.util.Locale

data class VideoItem(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val dateAddedSec: Long,
    val relativePath: String = "",
    val width: Int = 0,
    val height: Int = 0,
)

data class CompressionPlan(
    val targetBytes: Long,
    val videoBitrateBps: Int,
    val audioBitrateBps: Int,
    val targetHeight: Int?,
)

data class CompressionHistoryEntry(
    val id: String,
    val originalName: String,
    val outputName: String,
    val outputUri: String,
    val originalSizeBytes: Long,
    val compressedSizeBytes: Long,
    val targetMb: Double,
    val timestampMs: Long,
    val autoDeleteAtMs: Long? = null,
    val deletedAtMs: Long? = null,
)

data class PendingAutoDelete(
    val id: String,
    val outputUri: String,
    val outputName: String,
    val deleteAtMs: Long,
)

object Formatters {
    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "Unknown"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatDuration(durationMs: Long): String {
        if (durationMs <= 0L) return "0:00"
        val totalSeconds = durationMs / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }

    fun formatMbLabel(mb: Double): String {
        return if (mb % 1.0 == 0.0) {
            "${mb.toInt()} MB"
        } else {
            String.format(Locale.US, "%.1f MB", mb)
        }
    }
}
