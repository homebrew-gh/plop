package com.plop.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.plop.app.data.model.TagRecord
import com.plop.app.data.repo.PlopRepository
import com.plop.app.ui.components.EmptyPondCard
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.components.SectionHeader
import com.plop.app.ui.components.TagChip
import com.plop.app.ui.components.TagEditorSheet
import com.plop.app.ui.components.VisibilityBadge
import com.plop.app.ui.theme.PondColors
import com.plop.app.voice.VoiceTranscriber
import kotlinx.coroutines.launch

@Composable
fun TagsScreen(
    repository: PlopRepository,
    transcriber: VoiceTranscriber,
    snackbarHostState: SnackbarHostState,
) {
    val tags by repository.tags.collectAsState()
    val scope = rememberCoroutineScope()

    var editingTag by remember { mutableStateOf<TagRecord?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var seeding by remember { mutableStateOf(false) }

    val sorted = remember(tags) {
        tags.sortedWith(compareByDescending<TagRecord> { it.pinned }.thenBy { it.sort_order }.thenBy { it.name })
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SectionHeader(
                title = "Tags",
                subtitle = "Reusable instructions for your agents + personal notes",
                trailing = {
                    Button(
                        onClick = {
                            editingTag = null
                            showEditor = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Text("New", modifier = Modifier.padding(start = 4.dp))
                    }
                },
            )
        }

        if (sorted.isEmpty()) {
            item {
                EmptyPondCard(
                    title = "No tags yet",
                    subtitle = "Add starter tags for Paycheck, Warranty, and Summarize — or make your own.",
                    action = {
                        Button(
                            onClick = {
                                seeding = true
                                scope.launch {
                                    runCatching { repository.seedStarterTags() }
                                        .onSuccess {
                                            snackbarHostState.showSnackbar("Added ${it.size} starter tags.")
                                        }
                                        .onFailure {
                                            snackbarHostState.showSnackbar(it.message ?: "Failed to add starter tags.")
                                        }
                                    seeding = false
                                }
                            },
                            enabled = !seeding,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PondColors.Teal),
                        ) {
                            Text(if (seeding) "Adding…" else "Add starter tags")
                        }
                    },
                )
            }
        }

        items(sorted, key = { it.id }) { tag ->
            PondCard(
                onClick = {
                    editingTag = tag
                    showEditor = true
                },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        TagChip(label = tag.name, colorName = tag.color)
                        if (tag.pinned) {
                            Icon(
                                Icons.Rounded.PushPin,
                                contentDescription = "Pinned",
                                tint = PondColors.Koi,
                                modifier = Modifier.height(16.dp),
                            )
                        }
                        VisibilityBadge(tag.default_visibility)
                    }
                    Row {
                        IconButton(onClick = {
                            editingTag = tag
                            showEditor = true
                        }) {
                            Icon(Icons.Rounded.Edit, contentDescription = "Edit tag", tint = PondColors.Muted)
                        }
                        IconButton(onClick = {
                            scope.launch {
                                runCatching { repository.deleteTag(tag.id) }
                                    .onSuccess {
                                        val res = snackbarHostState.showSnackbar(
                                            message = "Deleted \"${tag.name}\"",
                                            actionLabel = "Undo",
                                            duration = SnackbarDuration.Short,
                                        )
                                        if (res == SnackbarResult.ActionPerformed) {
                                            runCatching { repository.restoreTag(tag.id) }
                                        }
                                    }
                                    .onFailure {
                                        snackbarHostState.showSnackbar(it.message ?: "Delete failed.")
                                    }
                            }
                        }) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete tag", tint = PondColors.Rose)
                        }
                    }
                }

                if (tag.instructions.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        tag.instructions,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (tag.notes.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Personal note: ${tag.notes}",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val metaParts = buildList {
                    tag.target_app?.takeIf { it.isNotBlank() }?.let { add("App: $it") }
                    tag.skill_hint?.takeIf { it.isNotBlank() }?.let { add("Skill: $it") }
                    if (tag.expects_review) add("Review expected")
                    tag.auto_expire_days?.let { add("TTL: ${it}d") }
                }
                if (metaParts.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(metaParts.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        if (sorted.isNotEmpty()) {
            item {
                OutlinedButton(
                    onClick = {
                        seeding = true
                        scope.launch {
                            runCatching { repository.seedStarterTags() }
                                .onSuccess { created ->
                                    snackbarHostState.showSnackbar(
                                        if (created.isEmpty()) "Starter tags already present."
                                        else "Added ${created.size} missing starter tag(s).",
                                    )
                                }
                            seeding = false
                        }
                    },
                    enabled = !seeding,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (seeding) "Checking…" else "Add missing starter tags")
                }
            }
        }
    }

    if (showEditor) {
        TagEditorSheet(
            existing = editingTag,
            transcriber = transcriber,
            onDismiss = { showEditor = false },
            onSave = { write, id, version ->
                runCatching {
                    if (id == null || version == null) repository.createTag(write)
                    else repository.updateTag(id, version, write)
                }
            },
        )
    }
}
