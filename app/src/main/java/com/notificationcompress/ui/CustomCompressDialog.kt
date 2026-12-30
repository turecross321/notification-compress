package com.notificationcompress.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notificationcompress.compress.CompressionCalculator
import com.notificationcompress.model.Formatters
import com.notificationcompress.model.VideoItem
import java.util.Locale

private val PRESET_TARGETS_MB = listOf(8.0, 10.0, 20.0, 50.0, 100.0)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomCompressDialog(
    video: VideoItem,
    initialTargetMb: Double,
    onDismiss: () -> Unit,
    onConfirm: (Double) -> Unit,
) {
    var targetText by remember(video.uri, initialTargetMb) {
        mutableStateOf(formatInputNumber(initialTargetMb))
    }

    val parsedTargetMb = targetText.trim().replace(',', '.').toDoubleOrNull()
    val isValidTarget = parsedTargetMb != null && parsedTargetMb > 0.5

    val previewText = remember(video.durationMs, video.width, video.height, parsedTargetMb) {
        if (parsedTargetMb != null && parsedTargetMb > 0.5) {
            val plan = CompressionCalculator.calculatePlan(
                durationMs = video.durationMs,
                targetMb = parsedTargetMb,
                originalWidth = video.width,
                originalHeight = video.height,
            )
            val bitrateLabel = formatBitrate(plan.videoBitrateBps)
            val resolutionLabel = plan.targetHeight?.let { "${it}p" } ?: "Original res"
            "$bitrateLabel • $resolutionLabel"
        } else {
            null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Compress Video",
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    VideoThumbnail(
                        uri = video.uri,
                        width = 84.dp,
                        height = 56.dp,
                        durationMs = video.durationMs,
                        cornerRadius = 10.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = video.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${Formatters.formatBytes(video.sizeBytes)} • ${Formatters.formatDuration(video.durationMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PRESET_TARGETS_MB.forEach { preset ->
                        val selected = parsedTargetMb != null &&
                            kotlin.math.abs(parsedTargetMb - preset) < 0.01
                        FilterChip(
                            selected = selected,
                            onClick = { targetText = formatInputNumber(preset) },
                            label = { Text(Formatters.formatMbLabel(preset)) },
                        )
                    }
                }

                OutlinedTextField(
                    value = targetText,
                    onValueChange = { input ->
                        if (input.isEmpty() || input.matches(Regex("^\\d*([.,]\\d{0,2})?$"))) {
                            targetText = input
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Target size") },
                    suffix = { Text("MB") },
                    singleLine = true,
                    isError = targetText.isNotBlank() && !isValidTarget,
                    supportingText = if (targetText.isNotBlank() && !isValidTarget) {
                        { Text("Enter a size greater than 0.5 MB") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )

                if (previewText != null) {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Estimated output",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Spacer(modifier = Modifier.height(0.dp))
                            Text(
                                text = previewText,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isValidTarget && parsedTargetMb != null) {
                        onConfirm(parsedTargetMb)
                    }
                },
                enabled = isValidTarget,
            ) {
                Text("Compress")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

private fun formatInputNumber(value: Double): String {
    return if (value % 1.0 == 0.0) {
        value.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", value)
    }
}

private fun formatBitrate(bps: Int): String {
    return if (bps >= 1_000_000) {
        String.format(Locale.US, "~%.1f Mbps", bps / 1_000_000.0)
    } else {
        String.format(Locale.US, "~%d kbps", (bps / 1_000).coerceAtLeast(1))
    }
}
