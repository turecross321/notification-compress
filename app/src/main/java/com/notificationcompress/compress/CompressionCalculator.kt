package com.notificationcompress.compress

import com.notificationcompress.model.CompressionPlan

object CompressionCalculator {
    const val SAFETY_FACTOR = 0.88
    private const val RETRY_TARGET_RATIO = 0.82
    private const val MIN_TARGET_BYTES = 256 * 1024L
    private const val MIN_VIDEO_BITRATE_BPS = 150_000L
    private const val MIN_RETRY_VIDEO_BITRATE_BPS = 80_000L
    private const val MAX_VIDEO_BITRATE_BPS = 12_000_000L

    fun maxAllowedBytes(targetMb: Double): Long {
        return (targetMb * 1024.0 * 1024.0).toLong().coerceAtLeast(MIN_TARGET_BYTES)
    }

    fun calculatePlan(
        durationMs: Long,
        targetMb: Double,
        originalWidth: Int = 0,
        originalHeight: Int = 0,
    ): CompressionPlan {
        val targetBytes = (targetMb * 1024.0 * 1024.0 * SAFETY_FACTOR)
            .toLong()
            .coerceAtLeast(MIN_TARGET_BYTES)

        val durationSec = (durationMs / 1000.0).coerceAtLeast(1.0)
        val totalBitrateBps = ((targetBytes * 8.0) / durationSec).toLong()

        val audioBitrateBps = when {
            totalBitrateBps < 450_000L -> 48_000
            totalBitrateBps < 900_000L -> 64_000
            totalBitrateBps < 2_000_000L -> 96_000
            else -> 128_000
        }

        val videoBitrateBps = (totalBitrateBps - audioBitrateBps)
            .coerceIn(MIN_VIDEO_BITRATE_BPS, MAX_VIDEO_BITRATE_BPS)
            .toInt()

        val capHeight = when {
            videoBitrateBps < 600_000 -> 480
            videoBitrateBps < 1_400_000 -> 720
            videoBitrateBps < 4_500_000 -> 1080
            else -> null
        }

        val shortEdge = if (originalWidth > 0 && originalHeight > 0) {
            minOf(originalWidth, originalHeight)
        } else {
            0
        }

        val targetHeight = if (capHeight != null && (shortEdge == 0 || shortEdge > capHeight)) {
            capHeight
        } else {
            null
        }

        return CompressionPlan(
            targetBytes = targetBytes,
            videoBitrateBps = videoBitrateBps,
            audioBitrateBps = audioBitrateBps,
            targetHeight = targetHeight,
        )
    }

    fun calculateRetryPlan(
        previousPlan: CompressionPlan,
        actualBytes: Long,
        maxAllowedBytes: Long,
        originalWidth: Int = 0,
        originalHeight: Int = 0,
        attempt: Int = 1,
    ): CompressionPlan {
        val safeActual = actualBytes.coerceAtLeast(1L)
        val scaleFactor = ((maxAllowedBytes * RETRY_TARGET_RATIO) / safeActual.toDouble())
            .coerceIn(0.25, 0.80)

        val newVideoBitrate = (previousPlan.videoBitrateBps * scaleFactor)
            .toLong()
            .coerceIn(MIN_RETRY_VIDEO_BITRATE_BPS, MAX_VIDEO_BITRATE_BPS)
            .toInt()

        val newAudioBitrate = when {
            newVideoBitrate < 400_000 -> 48_000
            newVideoBitrate < 900_000 -> 64_000
            else -> minOf(previousPlan.audioBitrateBps, 96_000)
        }

        val desiredCap = when {
            attempt >= 2 || newVideoBitrate < 350_000 -> 360
            newVideoBitrate < 900_000 -> 480
            else -> 720
        }

        val shortEdge = if (originalWidth > 0 && originalHeight > 0) {
            minOf(originalWidth, originalHeight)
        } else {
            0
        }

        val cappedHeight = if (shortEdge == 0 || shortEdge > desiredCap) desiredCap else null
        val targetHeight = when {
            previousPlan.targetHeight != null && cappedHeight != null ->
                minOf(previousPlan.targetHeight, cappedHeight)
            cappedHeight != null -> cappedHeight
            else -> previousPlan.targetHeight
        }

        return CompressionPlan(
            targetBytes = (maxAllowedBytes * RETRY_TARGET_RATIO)
                .toLong()
                .coerceAtLeast(MIN_TARGET_BYTES),
            videoBitrateBps = newVideoBitrate,
            audioBitrateBps = newAudioBitrate,
            targetHeight = targetHeight,
        )
    }
}
