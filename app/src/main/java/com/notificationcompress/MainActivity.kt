package com.notificationcompress

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.notificationcompress.compress.AutoDeleteWorker
import com.notificationcompress.compress.VideoCompressWorker
import com.notificationcompress.data.AppPrefs
import com.notificationcompress.data.VideoRepository
import com.notificationcompress.model.CompressionHistoryEntry
import com.notificationcompress.model.VideoItem
import com.notificationcompress.notification.NotificationHelper
import com.notificationcompress.ui.ActiveCompressionUi
import com.notificationcompress.ui.CustomCompressDialog
import com.notificationcompress.ui.HomeScreen
import com.notificationcompress.ui.WatchedFoldersDialog
import com.notificationcompress.ui.theme.NotificationCompressTheme
import com.notificationcompress.watcher.VideoWatchWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

class MainActivity : ComponentActivity() {

    private lateinit var prefs: AppPrefs

    private var hasNotificationPermission by mutableStateOf(false)
    private var hasVideoPermission by mutableStateOf(false)
    private var isIgnoringBatteryOptimizations by mutableStateOf(true)
    private var watchEnabled by mutableStateOf(true)
    private var defaultTargetMb by mutableDoubleStateOf(20.0)
    private var onlyNotifyIfLargerThanTarget by mutableStateOf(false)
    private var autoDeleteAfter10Min by mutableStateOf(false)
    private var watchAllFolders by mutableStateOf(false)
    private var watchedFolders by mutableStateOf<Set<String>>(AppPrefs.DEFAULT_WATCHED_FOLDERS)
    private var availableFolders by mutableStateOf<List<String>>(emptyList())
    private var showFoldersDialog by mutableStateOf(false)
    private var recentVideos by mutableStateOf<List<VideoItem>>(emptyList())
    private var history by mutableStateOf<List<CompressionHistoryEntry>>(emptyList())
    private var customDialogVideo by mutableStateOf<VideoItem?>(null)

    private var mediaObserverRegistered = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val debouncedMediaChangeRunnable = Runnable {
        loadRecentVideos()
        if (prefs.watchEnabled && VideoRepository.hasVideoPermission(this)) {
            VideoWatchWorker.triggerImmediateCheck(this)
        }
    }

    private val mediaObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            mainHandler.removeCallbacks(debouncedMediaChangeRunnable)
            mainHandler.postDelayed(debouncedMediaChangeRunnable, 500L)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val hadVideoPermissionBefore = hasVideoPermission
        refreshPermissionsState()

        if (!hadVideoPermissionBefore && hasVideoPermission) {
            onVideoPermissionNewlyGranted()
        } else if (hasVideoPermission) {
            loadRecentVideos()
        }
    }

    private val pickVideoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            openCustomDialogForUri(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        prefs = AppPrefs(this)
        loadPrefsState()
        refreshPermissionsState()

        if (hasVideoPermission) {
            seedBaselineAndArmWatcherIfNeeded()
            loadRecentVideos()
        }
        refreshHistory()

        handleIncomingIntent(intent)

        val workManager = WorkManager.getInstance(this)
        val workInfosFlow = workManager
            .getWorkInfosByTagFlow(VideoCompressWorker.WORK_TAG)
        val autoDeleteWorkInfosFlow = workManager
            .getWorkInfosByTagFlow(AutoDeleteWorker.WORK_TAG)

        setContent {
            NotificationCompressTheme {
                val workInfos by workInfosFlow.collectAsStateWithLifecycle(initialValue = emptyList())
                val autoDeleteWorkInfos by autoDeleteWorkInfosFlow.collectAsStateWithLifecycle(initialValue = emptyList())

                val activeCompressions = workInfos
                    .filter { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED }
                    .map { info ->
                        val videoUri = info.progress.getString(VideoCompressWorker.KEY_VIDEO_URI)
                        val name = info.progress.getString(VideoCompressWorker.KEY_DISPLAY_NAME)
                            ?.takeIf { it.isNotBlank() }
                            ?: "Compressing video..."
                        val progress = info.progress.getInt(VideoCompressWorker.KEY_PROGRESS, 0)
                        val targetMb = info.progress.getDouble(VideoCompressWorker.KEY_TARGET_MB, 0.0)
                            .takeIf { it > 0.0 }
                        ActiveCompressionUi(
                            workId = info.id,
                            videoUri = videoUri,
                            displayName = name,
                            progressPercent = progress,
                            targetMb = targetMb,
                            isEnqueued = info.state == WorkInfo.State.ENQUEUED,
                        )
                    }

                val finishedSignature = workInfos
                    .filter { it.state.isFinished }
                    .joinToString(",") { "${it.id}:${it.state.name}" }
                val autoDeleteFinishedSignature = autoDeleteWorkInfos
                    .filter { it.state.isFinished }
                    .joinToString(",") { "${it.id}:${it.state.name}" }

                LaunchedEffect(finishedSignature, autoDeleteFinishedSignature) {
                    refreshHistory()
                }

                HomeScreen(
                    hasNotificationPermission = hasNotificationPermission,
                    hasVideoPermission = hasVideoPermission,
                    isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                    watchEnabled = watchEnabled,
                    defaultTargetMb = defaultTargetMb,
                    onlyNotifyIfLargerThanTarget = onlyNotifyIfLargerThanTarget,
                    autoDeleteAfter10Min = autoDeleteAfter10Min,
                    watchAllFolders = watchAllFolders,
                    watchedFolders = watchedFolders,
                    activeCompressions = activeCompressions,
                    recentVideos = recentVideos,
                    history = history,
                    onRequestPermissions = { requestMissingPermissions() },
                    onRequestBatteryOptimizationExemption = { requestBatteryOptimizationExemption() },
                    onToggleWatchEnabled = { enabled ->
                        watchEnabled = enabled
                        prefs.watchEnabled = enabled
                        if (enabled && hasVideoPermission) {
                            seedBaselineAndArmWatcherIfNeeded()
                        } else if (!enabled) {
                            VideoWatchWorker.cancelWatcher(this@MainActivity)
                        }
                    },
                    onSelectDefaultTargetMb = { targetMb ->
                        defaultTargetMb = targetMb
                        prefs.defaultTargetMb = targetMb
                    },
                    onToggleOnlyNotifyIfLarger = { enabled ->
                        onlyNotifyIfLargerThanTarget = enabled
                        prefs.onlyNotifyIfLargerThanTarget = enabled
                    },
                    onToggleAutoDeleteAfter10Min = { enabled ->
                        autoDeleteAfter10Min = enabled
                        prefs.autoDeleteCompressedAfter10Min = enabled
                        if (!enabled) {
                            AutoDeleteWorker.cancelAll(this@MainActivity)
                            refreshHistory()
                        }
                    },
                    onEditWatchedFolders = {
                        loadAvailableFolders()
                        showFoldersDialog = true
                    },
                    onCancelCompression = { workId -> cancelCompression(workId) },
                    onPickVideo = { pickVideoLauncher.launch("video/*") },
                    onQuickCompress = { video -> startCompression(video, defaultTargetMb) },
                    onCustomCompress = { video -> customDialogVideo = video },
                    onRefreshVideos = { loadRecentVideos() },
                    onShareHistoryItem = { entry -> shareHistoryEntry(entry) },
                    onOpenHistoryItem = { entry -> openHistoryEntry(entry) },
                    onKeepHistoryItem = { entry ->
                        AutoDeleteWorker.cancelForEntry(this@MainActivity, entry.id)
                        refreshHistory()
                    },
                    onClearHistory = {
                        prefs.clearHistory()
                        refreshHistory()
                    },
                )

                val dialogVideo = customDialogVideo
                if (dialogVideo != null) {
                    CustomCompressDialog(
                        video = dialogVideo,
                        initialTargetMb = defaultTargetMb,
                        onDismiss = { customDialogVideo = null },
                        onConfirm = { targetMb ->
                            customDialogVideo = null
                            startCompression(dialogVideo, targetMb)
                        },
                    )
                }

                if (showFoldersDialog) {
                    WatchedFoldersDialog(
                        availableFolders = availableFolders,
                        watchAllFolders = watchAllFolders,
                        selectedFolders = watchedFolders,
                        onDismiss = { showFoldersDialog = false },
                        onSave = { all, folders ->
                            watchAllFolders = all
                            watchedFolders = folders
                            prefs.watchAllFolders = all
                            prefs.watchedFolders = folders
                            showFoldersDialog = false
                        },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        val hadVideoPermissionBefore = hasVideoPermission
        refreshPermissionsState()
        AutoDeleteWorker.reconcilePendingDeletions(this)
        refreshHistory()

        if (!hadVideoPermissionBefore && hasVideoPermission) {
            onVideoPermissionNewlyGranted()
        } else if (hasVideoPermission) {
            loadRecentVideos()
        }

        registerMediaObserver()
    }

    override fun onPause() {
        super.onPause()
        unregisterMediaObserver()
    }

    private fun loadPrefsState() {
        watchEnabled = prefs.watchEnabled
        defaultTargetMb = prefs.defaultTargetMb
        onlyNotifyIfLargerThanTarget = prefs.onlyNotifyIfLargerThanTarget
        autoDeleteAfter10Min = prefs.autoDeleteCompressedAfter10Min
        watchAllFolders = prefs.watchAllFolders
        watchedFolders = prefs.watchedFolders
    }

    private fun loadAvailableFolders() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                VideoRepository.getAvailableVideoFolders(this@MainActivity)
            }
            availableFolders = loaded
        }
    }

    private fun refreshPermissionsState() {
        hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        hasVideoPermission = VideoRepository.hasVideoPermission(this)
        val pm = getSystemService(PowerManager::class.java)
        isIgnoringBatteryOptimizations = pm?.isIgnoringBatteryOptimizations(packageName) ?: true
    }

    private fun requestBatteryOptimizationExemption() {
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(
                    this,
                    "Open App info → App battery usage → Unrestricted",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    private fun requestMissingPermissions() {
        val toRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!hasNotificationPermission) {
                toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
            if (!hasVideoPermission) {
                toRequest.add(Manifest.permission.READ_MEDIA_VIDEO)
            }
        } else if (!hasVideoPermission) {
            toRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }

        if (toRequest.isNotEmpty()) {
            permissionLauncher.launch(toRequest.toTypedArray())
        }
    }

    private fun onVideoPermissionNewlyGranted() {
        seedBaselineAndArmWatcherIfNeeded()
        loadRecentVideos()
    }

    private fun seedBaselineAndArmWatcherIfNeeded() {
        lifecycleScope.launch(Dispatchers.IO) {
            if (prefs.lastSeenDateAddedSec == 0L) {
                val (latestId, latestDateAddedSec) = VideoRepository.getLatestVideoSnapshot(this@MainActivity)
                prefs.lastSeenVideoId = latestId
                prefs.lastSeenDateAddedSec = latestDateAddedSec
            }
            if (prefs.watchEnabled) {
                VideoWatchWorker.ensureWatcherArmed(this@MainActivity)
            }
        }
    }

    private fun loadRecentVideos() {
        if (!VideoRepository.hasVideoPermission(this)) {
            recentVideos = emptyList()
            return
        }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                VideoRepository.getRecentVideos(this@MainActivity, limit = 30)
            }
            recentVideos = loaded
        }
    }

    private fun refreshHistory() {
        history = prefs.getHistory()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        val customUriStr = intent.getStringExtra(NotificationHelper.EXTRA_CUSTOM_VIDEO_URI)
        if (!customUriStr.isNullOrBlank()) {
            val notificationId = intent.getIntExtra(NotificationHelper.EXTRA_NOTIFICATION_ID, -1)
            NotificationHelper.dismissNotification(this, notificationId)

            val uri = Uri.parse(customUriStr)
            val displayName = intent.getStringExtra(NotificationHelper.EXTRA_CUSTOM_VIDEO_NAME)
                ?.takeIf { it.isNotBlank() }
                ?: "video.mp4"
            val sizeBytes = intent.getLongExtra(NotificationHelper.EXTRA_CUSTOM_VIDEO_SIZE, 0L)
            val durationMs = intent.getLongExtra(NotificationHelper.EXTRA_CUSTOM_VIDEO_DURATION, 0L)

            val initialVideo = VideoItem(
                id = uri.lastPathSegment?.toLongOrNull() ?: uri.toString().hashCode().toLong(),
                uri = uri,
                displayName = displayName,
                sizeBytes = sizeBytes,
                durationMs = durationMs,
                dateAddedSec = System.currentTimeMillis() / 1000L,
            )
            customDialogVideo = initialVideo

            // Enrich with width/height/metadata asynchronously if available
            lifecycleScope.launch {
                val enriched = withContext(Dispatchers.IO) {
                    VideoRepository.getVideoInfoFromUri(this@MainActivity, uri)
                }
                if (enriched != null && customDialogVideo?.uri == uri) {
                    customDialogVideo = enriched.copy(
                        displayName = enriched.displayName.ifBlank { displayName },
                        sizeBytes = if (enriched.sizeBytes > 0L) enriched.sizeBytes else sizeBytes,
                        durationMs = if (enriched.durationMs > 0L) enriched.durationMs else durationMs,
                    )
                }
            }

            intent.removeExtra(NotificationHelper.EXTRA_CUSTOM_VIDEO_URI)
            return
        }

        if (intent.action == Intent.ACTION_SEND && intent.type?.startsWith("video/") == true) {
            val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            if (streamUri != null) {
                openCustomDialogForUri(streamUri)
            }
            intent.action = null
        }
    }

    private fun openCustomDialogForUri(uri: Uri) {
        lifecycleScope.launch {
            val video = withContext(Dispatchers.IO) {
                VideoRepository.getVideoInfoFromUri(this@MainActivity, uri)
            }
            if (video != null) {
                customDialogVideo = video
            } else {
                Toast.makeText(
                    this@MainActivity,
                    "Unable to read selected video",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun startCompression(video: VideoItem, targetMb: Double) {
        VideoCompressWorker.enqueue(
            context = this,
            videoUri = video.uri,
            displayName = video.displayName,
            originalSizeBytes = video.sizeBytes,
            targetMb = targetMb,
        )
        Toast.makeText(
            this,
            "Compressing ${video.displayName}...",
            Toast.LENGTH_SHORT,
        ).show()
    }

    private fun cancelCompression(workId: UUID) {
        WorkManager.getInstance(this).cancelWorkById(workId)
    }

    private fun shareHistoryEntry(entry: CompressionHistoryEntry) {
        val uri = Uri.parse(entry.outputUri)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(shareIntent, "Share compressed video"))
        } catch (_: Exception) {
            Toast.makeText(this, "No app available to share video", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openHistoryEntry(entry: CompressionHistoryEntry) {
        val uri = Uri.parse(entry.outputUri)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/mp4")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(viewIntent)
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to open compressed video", Toast.LENGTH_SHORT).show()
        }
    }

    private fun registerMediaObserver() {
        if (mediaObserverRegistered) return
        try {
            contentResolver.registerContentObserver(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                true,
                mediaObserver,
            )
            mediaObserverRegistered = true
        } catch (_: Exception) {
            mediaObserverRegistered = false
        }
    }

    private fun unregisterMediaObserver() {
        mainHandler.removeCallbacks(debouncedMediaChangeRunnable)
        if (!mediaObserverRegistered) return
        try {
            contentResolver.unregisterContentObserver(mediaObserver)
        } catch (_: Exception) {
            // Ignore
        } finally {
            mediaObserverRegistered = false
        }
    }
}
