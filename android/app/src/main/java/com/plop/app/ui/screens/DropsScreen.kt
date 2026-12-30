package com.plop.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.BookmarkRemove
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.plop.app.data.model.Formatters
import com.plop.app.data.repo.PlopRepository
import com.plop.app.ui.components.EmptyPondCard
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.components.SectionHeader
import com.plop.app.ui.components.VisibilityBadge
import com.plop.app.ui.theme.PondColors
import kotlinx.coroutines.launch

@Composable
fun DropsScreen(
    repository: PlopRepository,
    snackbarHostState: SnackbarHostState,
    onOpenFile: (FileViewerTarget) -> Unit,
    onConnectAgent: () -> Unit = {},
) {
    val drops by repository.drops.collectAsState()
    val scope = rememberCoroutineScope()

    var stateFilter by remember { mutableStateOf("new") } // new | kept | all
    var sourceFilter by remember { mutableStateOf("all") } // all | worker | drop_only
    var search by remember { mutableStateOf("") }

    val filtered = remember(drops, stateFilter, sourceFilter, search) {
        val q = search.trim().lowercase()
        drops.filter { d ->
            val stateOk = stateFilter == "all" || d.state == stateFilter
            val srcOk = sourceFilter == "all" || d.source_agent_mode == sourceFilter
            val qOk = q.isEmpty() ||
                d.title.lowercase().contains(q) ||
                d.summary.lowercase().contains(q) ||
                d.source_agent_label.lowercase().contains(q) ||
                d.files.any { it.name.lowercase().contains(q) }
            stateOk && srcOk && qOk
        }
    }

    val newCount = drops.count { it.state == "new" }
    val keptCount = drops.count { it.state == "kept" }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionHeader(
                title = "From Agents",
                subtitle = "Documents left by Hermes or isolated drop-only agents",
            )
        }

        item {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Search documents or filenames…") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = stateFilter == "new",
                    onClick = { stateFilter = "new" },
                    label = { Text("New ($newCount)") },
                )
                FilterChip(
                    selected = stateFilter == "kept",
                    onClick = { stateFilter = "kept" },
                    label = { Text("Kept ($keptCount)") },
                )
                FilterChip(
                    selected = stateFilter == "all",
                    onClick = { stateFilter = "all" },
                    label = { Text("All (${drops.size})") },
                )
                FilterChip(
                    selected = sourceFilter == "worker",
                    onClick = { sourceFilter = if (sourceFilter == "worker") "all" else "worker" },
                    label = { Text("Hermes") },
                )
                FilterChip(
                    selected = sourceFilter == "drop_only",
                    onClick = { sourceFilter = if (sourceFilter == "drop_only") "all" else "drop_only" },
                    label = { Text("Drop-only") },
                )
            }
        }

        if (filtered.isEmpty()) {
            item {
                when {
                    drops.isEmpty() -> EmptyPondCard(
                        title = "No documents from agents yet",
                        subtitle = "Finished files left by your agents land here.",
                        action = {
                            Button(
                                onClick = onConnectAgent,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                            ) {
                                Text("Connect an agent")
                            }
                        },
                    )
                    sourceFilter != "all" || search.isNotBlank() -> EmptyPondCard(
                        title = "No matching documents",
                        subtitle = "No documents match your filters.",
                        action = {
                            OutlinedButton(
                                onClick = {
                                    sourceFilter = "all"
                                    search = ""
                                },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Clear filters")
                            }
                        },
                    )
                    stateFilter == "new" -> EmptyPondCard(
                        title = "No new documents",
                        subtitle = "Everything has been picked up and kept.",
                        action = {
                            OutlinedButton(
                                onClick = { stateFilter = "kept" },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Show Kept")
                            }
                        },
                    )
                    else -> EmptyPondCard(
                        title = "No kept documents yet",
                        subtitle = "Pick up a document from New to keep it here.",
                        action = {
                            OutlinedButton(
                                onClick = { stateFilter = "new" },
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Show New")
                            }
                        },
                    )
                }
            }
        }

        items(filtered, key = { it.id }) { drop ->
            PondCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(drop.title, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            "${drop.source_agent_label.ifBlank { "Agent" }} · ${if (drop.source_agent_mode == "drop_only") "drop-only" else "worker"} · ${Formatters.formatRelativeTime(drop.created_utc)}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    VisibilityBadge(drop.visibility)
                }

                if (drop.summary.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(drop.summary, style = MaterialTheme.typography.bodyMedium)
                }

                if (drop.files.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (file in drop.files) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onOpenFile(FileViewerTarget(isDrop = true, parentId = drop.id, file = file))
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.Description,
                                    contentDescription = null,
                                    tint = PondColors.Teal,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    file.name,
                                    modifier = Modifier.weight(1f),
                                    fontWeight = FontWeight.Medium,
                                    color = PondColors.TealDark,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(Formatters.formatBytes(file.bytes), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (drop.state == "new") {
                        Button(
                            onClick = {
                                scope.launch {
                                    runCatching { repository.keepDrop(drop.id) }
                                        .onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed to keep.") }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.BookmarkBorder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Pick Up & Keep", modifier = Modifier.padding(start = 6.dp))
                        }
                    } else {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    runCatching { repository.unkeepDrop(drop.id) }
                                        .onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed to move back.") }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) {
                            Icon(Icons.Rounded.BookmarkRemove, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Move to New", modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = {
                        scope.launch {
                            runCatching { repository.deleteDrop(drop.id) }
                                .onSuccess {
                                    val res = snackbarHostState.showSnackbar(
                                        message = "Deleted \"${drop.title}\"",
                                        actionLabel = "Undo",
                                        duration = SnackbarDuration.Short,
                                    )
                                    if (res == SnackbarResult.ActionPerformed) {
                                        runCatching { repository.restoreDrop(drop.id) }
                                    }
                                }
                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Delete failed.") }
                        }
                    }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete drop", tint = PondColors.Rose)
                    }
                }
            }
        }
    }
}
