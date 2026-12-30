package com.notificationcompress.data

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.os.OperationCanceledException
import android.util.LruCache
import android.util.Size

object VideoThumbnailLoader {

    private val cacheBytes: Int = run {
        val maxMemoryBytes = Runtime.getRuntime().maxMemory().coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        (maxMemoryBytes / 16).coerceIn(4 * 1024 * 1024, 24 * 1024 * 1024)
    }

    private val memoryCache = object : LruCache<String, Bitmap>(cacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int {
            return value.allocationByteCount.coerceAtLeast(1)
        }
    }

    fun getCached(uri: Uri, widthPx: Int, heightPx: Int): Bitmap? {
        val w = widthPx.coerceAtLeast(1)
        val h = heightPx.coerceAtLeast(1)
        return memoryCache.get(cacheKey(uri, w, h))
    }

    fun loadThumbnail(
        context: Context,
        uri: Uri,
        widthPx: Int,
        heightPx: Int,
        cancellationSignal: CancellationSignal? = null,
    ): Bitmap? {
        val w = widthPx.coerceAtLeast(1)
        val h = heightPx.coerceAtLeast(1)
        val key = cacheKey(uri, w, h)

        memoryCache.get(key)?.let { cached ->
            if (!cached.isRecycled) return cached
            memoryCache.remove(key)
        }

        if (cancellationSignal?.isCanceled == true) return null

        val appContext = context.applicationContext
        var bitmap: Bitmap? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            bitmap = try {
                appContext.contentResolver.loadThumbnail(uri, Size(w, h), cancellationSignal)
            } catch (_: OperationCanceledException) {
                return null
            } catch (_: Exception) {
                null
            }
        }

        if (bitmap == null && cancellationSignal?.isCanceled != true) {
            bitmap = loadViaMetadataRetriever(appContext, uri, w, h)
        }

        if (bitmap != null && !bitmap.isRecycled) {
            memoryCache.put(key, bitmap)
        }
        return bitmap
    }

    fun loadNotificationThumbnail(context: Context, uri: Uri): Bitmap? {
        return loadThumbnail(
            context = context,
            uri = uri,
            widthPx = 640,
            heightPx = 360,
        )
    }

    private fun loadViaMetadataRetriever(
        context: Context,
        uri: Uri,
        widthPx: Int,
        heightPx: Int,
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    -1L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    widthPx,
                    heightPx,
                )
            } else {
                val frame = retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (frame != null && (frame.width > widthPx || frame.height > heightPx)) {
                    val scale = minOf(
                        widthPx.toFloat() / frame.width.toFloat(),
                        heightPx.toFloat() / frame.height.toFloat(),
                    )
                    val targetW = (frame.width * scale).toInt().coerceAtLeast(1)
                    val targetH = (frame.height * scale).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(frame, targetW, targetH, true)
                } else {
                    frame
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun cacheKey(uri: Uri, widthPx: Int, heightPx: Int): String {
        return "$uri@${widthPx}x$heightPx"
    }
}
