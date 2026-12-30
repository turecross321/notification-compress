package com.notificationcompress.ui

import android.net.Uri
import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notificationcompress.model.CompressionHistoryEntry
import com.notificationcompress.model.Formatters
import com.notificationcompress.model.VideoItem
import java.util.Date
import java.util.UUID

data class ActiveCompressionUi(
    val workId: UUID,
    val videoUri: String?,
    val displayName: String,
    val progressPercent: Int,
    val targetMb: Double?,
    val isEnqueued: Boolean,
)

private val WATCHER_TARGET_PRESETS_MB = listOf(10.0, 20.0, 50.0)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    hasNotificationPermission: Boolean,
    hasVideoPermission: Boolean,
    isIgnoringBatteryOptimizations: Boolean,
    watchEnabled: Boolean,
    defaultTargetMb: Double,
    onlyNotifyIfLargerThanTarget: Boolean,
    autoDeleteAfter10Min: Boolean,
    watchAllFolders: Boolean,
    watchedFolders: Set<String>,
    activeCompressions: List<ActiveCompressionUi>,
    recentVideos: List<VideoItem>,
    history: List<CompressionHistoryEntry>,
    onRequestPermissions: () -> Unit,
    onRequestBatteryOptimizationExemption: () -> Unit,
    onToggleWatchEnabled: (Boolean) -> Unit,
    onSelectDefaultTargetMb: (Double) -> Unit,
    onToggleOnlyNotifyIfLarger: (Boolean) -> Unit,
    onToggleAutoDeleteAfter10Min: (Boolean) -> Unit,
    onEditWatchedFolders: () -> Unit,
    onCancelCompression: (UUID) -> Unit,
    onPickVideo: () -> Unit,
    onQuickCompress: (VideoItem) -> Unit,
    onCustomCompress: (VideoItem) -> Unit,
    onRefreshVideos: () -> Unit,
    onShareHistoryItem: (CompressionHistoryEntry) -> Unit,
    onOpenHistoryItem: (CompressionHistoryEntry) -> Unit,
    onKeepHistoryItem: (CompressionHistoryEntry) -> Unit,
    onClearHistory: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "notification-compress",
                        fontWeight = FontWeight.SemiBold,
                    )
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!hasNotificationPermission || !hasVideoPermission) {
                item(key = "permissions_banner") {
                    PermissionsBannerCard(
                        hasNotificationPermission = hasNotificationPermission,
                        hasVideoPermission = hasVideoPermission,
                        onRequestPermissions = onRequestPermissions,
                    )
                }
            }

            if (watchEnabled && hasNotificationPermission && hasVideoPermission && !isIgnoringBatteryOptimizations) {
                item(key = "battery_optimization_banner") {
                    BatteryOptimizationBannerCard(
                        onRequestExemption = onRequestBatteryOptimizationExemption,
                    )
                }
            }

            item(key = "watcher_card") {
                WatcherSettingsCard(
                    watchEnabled = watchEnabled,
                    defaultTargetMb = defaultTargetMb,
                    onlyNotifyIfLargerThanTarget = onlyNotifyIfLargerThanTarget,
                    autoDeleteAfter10Min = autoDeleteAfter10Min,
                    watchAllFolders = watchAllFolders,
                    watchedFolders = watchedFolders,
                    onToggleWatchEnabled = onToggleWatchEnabled,
                    onSelectDefaultTargetMb = onSelectDefaultTargetMb,
                    onToggleOnlyNotifyIfLarger = onToggleOnlyNotifyIfLarger,
                    onToggleAutoDeleteAfter10Min = onToggleAutoDeleteAfter10Min,
                    onEditWatchedFolders = onEditWatchedFolders,
                )
            }

            if (activeCompressions.isNotEmpty()) {
                items(
                    items = activeCompressions,
                    key = { "active_${it.workId}" },
                ) { active ->
                    ActiveCompressionCard(
                        active = active,
                        onCancel = { onCancelCompression(active.workId) },
                    )
                }
            }

            item(key = "pick_video_button") {
                FilledTonalButton(
                    onClick = onPickVideo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Pick Video from Device",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            item(key = "recent_videos_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Recent Videos",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    IconButton(onClick = onRefreshVideos) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh recent videos",
                        )
                    }
                }
            }

            if (!hasVideoPermission) {
                item(key = "recent_videos_no_permission") {
                    EmptySectionCard(
                        message = "Grant video access to browse and compress recent recordings here.",
                    )
                }
            } else if (recentVideos.isEmpty()) {
                item(key = "recent_videos_empty") {
                    EmptySectionCard(
                        message = "No recent videos found on this device.",
                    )
                }
            } else {
                items(
                    items = recentVideos,
                    key = { "video_${it.id}_${it.uri}" },
                ) { video ->
                    RecentVideoRowCard(
                        video = video,
                        defaultTargetMb = defaultTargetMb,
                        onQuickCompress = { onQuickCompress(video) },
                        onCustomCompress = { onCustomCompress(video) },
                    )
                }
            }

            if (history.isNotEmpty()) {
                item(key = "history_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Compressed History",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(onClick = onClearHistory) {
                            Text("Clear")
                        }
                    }
                }

                items(
                    items = history,
                    key = { "history_${it.id}_${it.timestampMs}" },
                ) { entry ->
                    HistoryEntryCard(
                        entry = entry,
                        onShare = { onShareHistoryItem(entry) },
                        onOpen = { onOpenHistoryItem(entry) },
                        onKeep = { onKeepHistoryItem(entry) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionsBannerCard(
    hasNotificationPermission: Boolean,
    hasVideoPermission: Boolean,
    onRequestPermissions: () -> Unit,
) {
    val missingSummary = when {
        !hasNotificationPermission && !hasVideoPermission ->
            "Allow notifications and video access so new recordings can be detected and compressed in one tap."
        !hasNotificationPermission ->
            "Allow notifications to receive quick compress prompts when a new video is saved."
        else ->
            "Allow video access to detect new recordings and list your recent videos."
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Notifications,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Text(
                    text = "Permissions needed",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                text = missingSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Button(onClick = onRequestPermissions) {
                Text("Grant permissions")
            }
        }
    }
}

@Composable
private fun BatteryOptimizationBannerCard(
    onRequestExemption: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Notifications,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                Text(
                    text = "Allow unrestricted background wakeup",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
            }
            Text(
                text = "Adaptive Battery Saver can delay new-video notifications. Allowing unrestricted battery only lets Android deliver the video-saved event — the app stays asleep at 0% idle usage.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            Button(onClick = onRequestExemption) {
                Text("Allow unrestricted")
            }
        }
    }
}

@Composable
private fun WatcherSettingsCard(
    watchEnabled: Boolean,
    defaultTargetMb: Double,
    onlyNotifyIfLargerThanTarget: Boolean,
    autoDeleteAfter10Min: Boolean,
    watchAllFolders: Boolean,
    watchedFolders: Set<String>,
    onToggleWatchEnabled: (Boolean) -> Unit,
    onSelectDefaultTargetMb: (Double) -> Unit,
    onToggleOnlyNotifyIfLarger: (Boolean) -> Unit,
    onToggleAutoDeleteAfter10Min: (Boolean) -> Unit,
    onEditWatchedFolders: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Notify on new video",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Show a quick-compress notification when a new video is saved",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = watchEnabled,
                    onCheckedChange = onToggleWatchEnabled,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "One-tap target size",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    WATCHER_TARGET_PRESETS_MB.forEach { preset ->
                        val selected = kotlin.math.abs(defaultTargetMb - preset) < 0.01
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectDefaultTargetMb(preset) },
                            label = { Text(Formatters.formatMbLabel(preset)) },
                        )
                    }
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Only notify if larger than target",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = onlyNotifyIfLargerThanTarget,
                    onCheckedChange = onToggleOnlyNotifyIfLarger,
                    enabled = watchEnabled,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Watched folders",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val folderSummary = when {
                        watchAllFolders -> "All video folders"
                        watchedFolders.isEmpty() -> "No folders selected"
                        watchedFolders.size <= 2 -> watchedFolders.sorted().joinToString(", ")
                        else -> "${watchedFolders.sorted().take(2).joinToString(", ")} +${watchedFolders.size - 2} more"
                    }
                    Text(
                        text = folderSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                TextButton(
                    onClick = onEditWatchedFolders,
                    enabled = watchEnabled,
                ) {
                    Text("Adjust")
                }
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Auto-delete after 10 min",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = "Automatically delete compressed results 10 minutes after finishing",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = autoDeleteAfter10Min,
                    onCheckedChange = onToggleAutoDeleteAfter10Min,
                )
            }
        }
    }
}

@Composable
private fun ActiveCompressionCard(
    active: ActiveCompressionUi,
    onCancel: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VideoThumbnail(
                    uri = active.videoUri?.takeIf { it.isNotBlank() }?.let { Uri.parse(it) },
                    width = 56.dp,
                    height = 42.dp,
                    cornerRadius = 8.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (active.isEnqueued) "Queued for compression" else "Compressing video",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = active.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Text(
                    text = "${active.progressPercent.coerceIn(0, 100)}%",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }

            if (active.isEnqueued && active.progressPercent <= 0) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(
                    progress = { (active.progressPercent.coerceIn(0, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = active.targetMb?.let { "Target <${Formatters.formatMbLabel(it)}" } ?: "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                TextButton(onClick = onCancel) {
                    Text("Cancel")
                }
            }
        }
    }
}

@Composable
private fun RecentVideoRowCard(
    video: VideoItem,
    defaultTargetMb: Double,
    onQuickCompress: () -> Unit,
    onCustomCompress: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VideoThumbnail(
                    uri = video.uri,
                    width = 96.dp,
                    height = 60.dp,
                    durationMs = video.durationMs,
                    cornerRadius = 10.dp,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = video.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val folderSuffix = video.relativePath.trim('/').takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""
                    Text(
                        text = "${Formatters.formatBytes(video.sizeBytes)}$folderSuffix",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onQuickCompress,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "<${Formatters.formatMbLabel(defaultTargetMb)}",
                        maxLines = 1,
                    )
                }
                OutlinedButton(
                    onClick = onCustomCompress,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = "Custom",
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryEntryCard(
    entry: CompressionHistoryEntry,
    onShare: () -> Unit,
    onOpen: () -> Unit,
    onKeep: () -> Unit,
) {
    val context = LocalContext.current
    val isDeleted = entry.deletedAtMs != null
    val deleteTimeLabel = remember(entry.autoDeleteAtMs) {
        entry.autoDeleteAtMs?.let { DateFormat.getTimeFormat(context).format(Date(it)) }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VideoThumbnail(
                uri = if (isDeleted) {
                    null
                } else {
                    entry.outputUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                },
                width = 64.dp,
                height = 46.dp,
                cornerRadius = 8.dp,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = entry.outputName.ifBlank { entry.originalName },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = "${Formatters.formatBytes(entry.originalSizeBytes)} → ${Formatters.formatBytes(entry.compressedSizeBytes)}",
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                if (isDeleted) {
                    Text(
                        text = "Auto-deleted",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else if (deleteTimeLabel != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Auto-deletes at $deleteTimeLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        TextButton(
                            onClick = onKeep,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(24.dp),
                        ) {
                            Text(
                                text = "Keep",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }

            if (!isDeleted) {
                IconButton(onClick = onShare) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = "Share compressed video",
                    )
                }
                IconButton(onClick = onOpen) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Open compressed video",
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptySectionCard(message: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
    ) {
        Text(
            text = message,
            modifier = Modifier.padding(16.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
