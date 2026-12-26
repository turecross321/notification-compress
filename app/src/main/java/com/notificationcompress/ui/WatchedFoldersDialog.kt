package com.notificationcompress.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.notificationcompress.data.AppPrefs

@Composable
fun WatchedFoldersDialog(
    availableFolders: List<String>,
    watchAllFolders: Boolean,
    selectedFolders: Set<String>,
    onDismiss: () -> Unit,
    onSave: (watchAll: Boolean, folders: Set<String>) -> Unit,
) {
    var allFolders by remember(watchAllFolders) { mutableStateOf(watchAllFolders) }
    var currentSelected by remember(selectedFolders) { mutableStateOf(selectedFolders) }
    var folderList by remember(availableFolders, selectedFolders) {
        mutableStateOf(
            (availableFolders + selectedFolders)
                .map { AppPrefs.normalizeFolderPath(it) }
                .filter { it.isNotBlank() }
                .distinctBy { it.lowercase() }
                .sortedWith(String.CASE_INSENSITIVE_ORDER)
        )
    }
    var customInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Watched Folders",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Choose which folders trigger a compression notification when a new video is saved.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Watch all video folders",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = allFolders,
                        onCheckedChange = { allFolders = it },
                    )
                }

                if (!allFolders) {
                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = customInput,
                            onValueChange = { customInput = it },
                            label = { Text("Add folder (e.g. Movies/Clips)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                val cleaned = AppPrefs.normalizeFolderPath(customInput)
                                if (cleaned.isNotBlank()) {
                                    if (folderList.none { it.equals(cleaned, ignoreCase = true) }) {
                                        folderList = (folderList + cleaned)
                                            .sortedWith(String.CASE_INSENSITIVE_ORDER)
                                    }
                                    currentSelected = currentSelected + cleaned
                                    customInput = ""
                                }
                            },
                            enabled = AppPrefs.normalizeFolderPath(customInput).isNotBlank(),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "Add folder",
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                    ) {
                        items(
                            items = folderList,
                            key = { it.lowercase() },
                        ) { folder ->
                            val isChecked = currentSelected.any { it.equals(folder, ignoreCase = true) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        currentSelected = if (isChecked) {
                                            currentSelected.filterNot { it.equals(folder, ignoreCase = true) }.toSet()
                                        } else {
                                            currentSelected + folder
                                        }
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = isChecked,
                                    onCheckedChange = { checked ->
                                        currentSelected = if (checked) {
                                            currentSelected + folder
                                        } else {
                                            currentSelected.filterNot { it.equals(folder, ignoreCase = true) }.toSet()
                                        }
                                    },
                                )
                                Text(
                                    text = folder,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(allFolders, currentSelected) },
            ) {
                Text("Save")
            }
        },
    )
}
