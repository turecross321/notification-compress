package com.notificationcompress.compress

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.notificationcompress.data.AppPrefs
import com.notificationcompress.model.CompressionPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class CompressionOutcome(
    val outputUri: Uri,
    val outputName: String,
    val compressedSizeBytes: Long,
    val originalSizeBytes: Long,
)

object VideoCompressor {
    private const val PROGRESS_POLL_INTERVAL_MS = 400L
    private const val MAX_RETRY_PASSES = 2

    private data class VideoMetadata(
        val durationMs: Long,
        val width: Int,
        val height: Int,
    )

    @OptIn(UnstableApi::class)
    suspend fun compressToTarget(
        context: Context,
        inputUri: Uri,
        originalDisplayName: String,
        originalSizeBytes: Long,
        targetMb: Double,
        onProgress: (Int) -> Unit,
    ): CompressionOutcome {
        val appContext = context.applicationContext
        val metadata = withContext(Dispatchers.IO) {
            extractMetadata(appContext, inputUri)
        }

        val maxAllowedBytes = CompressionCalculator.maxAllowedBytes(targetMb)
        var plan = CompressionCalculator.calculatePlan(
            durationMs = metadata.durationMs,
            targetMb = targetMb,
            originalWidth = metadata.width,
            originalHeight = metadata.height,
        )

        val tempFiles = mutableListOf<File>()
        try {
            var currentFile = File(appContext.cacheDir, "compress_${UUID.randomUUID()}.mp4")
            tempFiles.add(currentFile)

            transcodeToTempFile(
                context = appContext,
                inputUri = inputUri,
                outputFile = currentFile,
                plan = plan,
                onProgress = onProgress,
            )

            var actualBytes = currentFile.length()
            if (!currentFile.exists() || actualBytes <= 0L) {
                throw IOException("Compressed output file is empty or missing")
            }

            // Strict size guarantee: if output >= targetMb, re-encode tighter until strictly under
            var retryAttempt = 1
            while (actualBytes >= maxAllowedBytes && retryAttempt <= MAX_RETRY_PASSES) {
                plan = CompressionCalculator.calculateRetryPlan(
                    previousPlan = plan,
                    actualBytes = actualBytes,
                    maxAllowedBytes = maxAllowedBytes,
                    originalWidth = metadata.width,
                    originalHeight = metadata.height,
                    attempt = retryAttempt,
                )

                val retryFile = File(appContext.cacheDir, "compress_retry_${UUID.randomUUID()}.mp4")
                tempFiles.add(retryFile)

                transcodeToTempFile(
                    context = appContext,
                    inputUri = inputUri,
                    outputFile = retryFile,
                    plan = plan,
                    onProgress = { retryProgress ->
                        // Keep progress moving smoothly near the end during a retry pass
                        val mapped = (50 + (retryProgress * 49) / 100).coerceIn(50, 99)
                        onProgress(mapped)
                    },
                )

                val retryBytes = retryFile.length()
                if (retryFile.exists() && retryBytes > 0L && retryBytes < actualBytes) {
                    currentFile.delete()
                    currentFile = retryFile
                    actualBytes = retryBytes
                } else {
                    retryFile.delete()
                    break
                }
                retryAttempt++
            }

            val desiredName = buildOutputFileName(originalDisplayName, targetMb)
            val (outputUri, finalOutputName) = withContext(Dispatchers.IO) {
                saveToMediaStore(appContext, currentFile, desiredName)
            }

            return CompressionOutcome(
                outputUri = outputUri,
                outputName = finalOutputName,
                compressedSizeBytes = actualBytes,
                originalSizeBytes = originalSizeBytes,
            )
        } finally {
            tempFiles.forEach { file ->
                if (file.exists()) {
                    file.delete()
                }
            }
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun transcodeToTempFile(
        context: Context,
        inputUri: Uri,
        outputFile: File,
        plan: CompressionPlan,
        onProgress: (Int) -> Unit,
    ): ExportResult = suspendCancellableCoroutine { continuation ->
        val mainLooper = Looper.getMainLooper()
        val mainHandler = Handler(mainLooper)
        val finished = AtomicBoolean(false)
        val progressHolder = ProgressHolder()

        var transformer: Transformer? = null

        val pollRunnable = object : Runnable {
            override fun run() {
                if (finished.get() || !continuation.isActive) return
                val activeTransformer = transformer ?: return
                val state = activeTransformer.getProgress(progressHolder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(progressHolder.progress.coerceIn(0, 99))
                }
                mainHandler.postDelayed(this, PROGRESS_POLL_INTERVAL_MS)
            }
        }

        val listener = object : Transformer.Listener {
            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                if (finished.compareAndSet(false, true)) {
                    mainHandler.removeCallbacks(pollRunnable)
                    if (continuation.isActive) {
                        continuation.resume(exportResult)
                    }
                }
            }

            override fun onError(
                composition: Composition,
                exportResult: ExportResult,
                exportException: ExportException,
            ) {
                if (finished.compareAndSet(false, true)) {
                    mainHandler.removeCallbacks(pollRunnable)
                    if (continuation.isActive) {
                        continuation.resumeWithException(exportException)
                    }
                }
            }
        }

        continuation.invokeOnCancellation {
            finished.set(true)
            mainHandler.post {
                mainHandler.removeCallbacks(pollRunnable)
                try {
                    transformer?.cancel()
                } catch (_: Exception) {
                }
            }
        }

        mainHandler.post {
            if (finished.get() || !continuation.isActive) return@post
            try {
                val encoderFactory = DefaultEncoderFactory.Builder(context)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder()
                            .setBitrate(plan.videoBitrateBps)
                            .build()
                    )
                    .build()

                val videoEffects = buildList<Effect> {
                    plan.targetHeight?.let { height ->
                        add(Presentation.createForHeight(height))
                    }
                }

                val editedMediaItem = EditedMediaItem.Builder(MediaItem.fromUri(inputUri))
                    .setEffects(Effects(emptyList(), videoEffects))
                    .build()

                // Tone-map HDR sources to standard SDR so output H.264/AAC MP4 plays everywhere
                val sequence = EditedMediaItemSequence.Builder(editedMediaItem).build()
                val composition = Composition.Builder(sequence)
                    .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                    .build()

                val builtTransformer = Transformer.Builder(context)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoderFactory)
                    .setLooper(mainLooper)
                    .addListener(listener)
                    .build()

                transformer = builtTransformer
                builtTransformer.start(composition, outputFile.absolutePath)
                mainHandler.postDelayed(pollRunnable, PROGRESS_POLL_INTERVAL_MS)
            } catch (t: Throwable) {
                if (finished.compareAndSet(false, true)) {
                    mainHandler.removeCallbacks(pollRunnable)
                    if (continuation.isActive) {
                        continuation.resumeWithException(t)
                    }
                }
            }
        }
    }

    private fun extractMetadata(context: Context, uri: Uri): VideoMetadata {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val rawWidth = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val rawHeight = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            val (width, height) = if (rotation == 90 || rotation == 270) {
                rawHeight to rawWidth
            } else {
                rawWidth to rawHeight
            }
            VideoMetadata(durationMs = durationMs, width = width, height = height)
        } catch (_: Exception) {
            VideoMetadata(durationMs = 0L, width = 0, height = 0)
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun buildOutputFileName(originalDisplayName: String, targetMb: Double): String {
        val baseName = originalDisplayName
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "video" }

        val targetLabel = if (targetMb % 1.0 == 0.0) {
            targetMb.toInt().toString()
        } else {
            String.format(Locale.US, "%.1f", targetMb)
        }

        return "${baseName}_${targetLabel}mb.mp4"
    }

    private fun saveToMediaStore(
        context: Context,
        tempFile: File,
        outputName: String,
    ): Pair<Uri, String> {
        val resolver = context.contentResolver
        val prefs = AppPrefs(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativePath = "${Environment.DIRECTORY_MOVIES}/${AppPrefs.OUTPUT_SUBDIR}"
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, outputName)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }

            val outputUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("Failed to create MediaStore entry for $outputName")

            try {
                resolver.openOutputStream(outputUri)?.use { outputStream ->
                    tempFile.inputStream().use { inputStream ->
                        inputStream.copyTo(outputStream)
                    }
                } ?: throw IOException("Failed to open output stream for $outputUri")

                // Register output name BEFORE finalizing IS_PENDING = 0 so the watcher ignores it
                prefs.addOwnOutputName(outputName)

                val finalizeValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(outputUri, finalizeValues, null, null)
                return outputUri to outputName
            } catch (e: Exception) {
                resolver.delete(outputUri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            val outputDir = File(moviesDir, AppPrefs.OUTPUT_SUBDIR).apply { mkdirs() }
            var destFile = File(outputDir, outputName)
            if (destFile.exists()) {
                val stem = outputName.removeSuffix(".mp4")
                destFile = File(outputDir, "${stem}_${System.currentTimeMillis()}.mp4")
            }
            val finalName = destFile.name

            // Register output name BEFORE writing/inserting so the watcher ignores it
            prefs.addOwnOutputName(finalName)
            tempFile.copyTo(destFile, overwrite = true)

            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, finalName)
                put(MediaStore.Video.Media.TITLE, finalName.removeSuffix(".mp4"))
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                @Suppress("DEPRECATION")
                put(MediaStore.Video.Media.DATA, destFile.absolutePath)
                put(MediaStore.Video.Media.SIZE, destFile.length())
            }

            val insertedUri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            if (insertedUri != null) {
                return insertedUri to finalName
            }

            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf("video/mp4"),
                null,
            )
            return Uri.fromFile(destFile) to finalName
        }
    }
}
