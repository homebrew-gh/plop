package com.plop.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.plop.app.data.db.PendingPlopEntity
import com.plop.app.data.model.Formatters
import com.plop.app.data.model.JobRecord
import com.plop.app.data.model.StagedUploadFile
import com.plop.app.data.model.TagRecord
import com.plop.app.data.repo.PlopRepository
import com.plop.app.ui.components.EmptyPondCard
import com.plop.app.ui.components.InfoBanner
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.components.StatusPill
import com.plop.app.ui.components.TagChip
import com.plop.app.ui.components.VisibilityBadge
import com.plop.app.ui.components.VoiceMicButton
import com.plop.app.ui.components.appendDictation
import com.plop.app.ui.theme.PondColors
import com.plop.app.voice.VoiceTranscriber
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QueueScreen(
    repository: PlopRepository,
    transcriber: VoiceTranscriber,
    snackbarHostState: SnackbarHostState,
    onOpenFile: (FileViewerTarget) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val account by repository.account.collectAsState()
    val tags by repository.tags.collectAsState()
    val jobs by repository.jobs.collectAsState()
    val pending by repository.pendingPlops.collectAsState()
    val syncStatus by repository.syncStatus.collectAsState()

    var statusFilter by remember { mutableStateOf("all") }
    var search by remember { mutableStateOf("") }
    var selectedJobId by remember { mutableStateOf<String?>(null) }

    var showCompose by remember { mutableStateOf(false) }
    var composeStaged by remember { mutableStateOf<List<StagedUploadFile>>(emptyList()) }
    var cameraTempFile by remember { mutableStateOf<File?>(null) }
    var seeding by remember { mutableStateOf(false) }

    val tagsById = remember(tags) { tags.associateBy { it.id } }

    val filteredJobs = remember(jobs, statusFilter, search) {
        val q = search.trim().lowercase()
        jobs.filter { j ->
            val stOk = statusFilter == "all" || j.status == statusFilter
            val qOk = q.isEmpty() ||
                j.note.lowercase().contains(q) ||
                (j.tag_slug_snapshot?.lowercase()?.contains(q) == true) ||
                (j.result_summary?.lowercase()?.contains(q) == true) ||
                (j.error_message?.lowercase()?.contains(q) == true) ||
                j.files.any { it.name.lowercase().contains(q) }
            stOk && qOk
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { repository.stagedFiles.stageUris(uris) }
                .onSuccess { staged ->
                    composeStaged = composeStaged + staged
                    showCompose = true
                }
                .onFailure {
                    snackbarHostState.showSnackbar(it.message ?: "Could not stage selected file.")
                }
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { ok ->
        val f = cameraTempFile
        cameraTempFile = null
        if (!ok || f == null || !f.exists() || f.length() <= 0L) {
            f?.delete()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            runCatching {
                repository.stagedFiles.stageLocalFile(f, "scan_${System.currentTimeMillis()}.jpg", "image/jpeg")
            }.onSuccess { staged ->
                f.delete()
                composeStaged = composeStaged + staged
                showCompose = true
            }.onFailure {
                f.delete()
                snackbarHostState.showSnackbar(it.message ?: "Could not attach photo.")
            }
        }
    }

    fun launchCamera() {
        runCatching {
            val dir = File(context.cacheDir, "camera").apply { mkdirs() }
            val photo = File(dir, "plop_${System.currentTimeMillis()}.jpg")
            cameraTempFile = photo
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", photo)
            cameraLauncher.launch(uri)
        }.onFailure {
            scope.launch { snackbarHostState.showSnackbar("Camera unavailable on this device.") }
        }
    }

    PullToRefreshBox(
        isRefreshing = syncStatus.busy,
        onRefresh = {
            scope.launch {
                repository.drainOutbox()
                repository.refreshAll(forceFull = true)
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Quick drop action bar
            item {
                PondCard(containerColor = PondColors.Well.copy(alpha = 0.7f), contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = { filePicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.AttachFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Drop File", modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { launchCamera() },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Camera", modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { showCompose = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(vertical = 10.dp, horizontal = 8.dp),
                        ) {
                            Icon(Icons.Rounded.EditNote, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("Note", modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                        }
                    }
                }
            }

            if (!syncStatus.error.isNullOrBlank()) {
                item {
                    InfoBanner(text = syncStatus.error!!, isError = true)
                }
            }

            // Offline outbox cards
            if (pending.isNotEmpty()) {
                item {
                    Text(
                        "Sending Outbox (${pending.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = PondColors.TealDark,
                    )
                }
                items(pending, key = { "outbox-${it.externalId}" }) { item ->
                    PendingOutboxCard(
                        item = item,
                        onRetry = { scope.launch { repository.retryPendingPlop(item.externalId) } },
                        onDiscard = { scope.launch { repository.discardPendingPlop(item.externalId) } },
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search jobs, tags, filenames, notes…") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
            }

            item {
                val counts = remember(jobs) { jobs.groupingBy { it.status }.eachCount() }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val filters = listOf(
                        "all" to "All (${jobs.size})",
                        "needs_review" to "Review (${counts["needs_review"] ?: 0})",
                        "waiting" to "Waiting (${counts["waiting"] ?: 0})",
                        "running" to "Working (${counts["running"] ?: 0})",
                        "done" to "Done (${counts["done"] ?: 0})",
                        "failed" to "Failed (${counts["failed"] ?: 0})",
                        "cancelled" to "Cancelled (${counts["cancelled"] ?: 0})",
                    )
                    for ((key, label) in filters) {
                        FilterChip(
                            selected = statusFilter == key,
                            onClick = { statusFilter = key },
                            label = { Text(label) },
                        )
                    }
                }
            }

            if (filteredJobs.isEmpty() && pending.isEmpty()) {
                item {
                    EmptyPondCard(
                        title = if (jobs.isEmpty()) "The pond is quiet" else "No matching jobs",
                        subtitle = if (tags.isEmpty()) {
                            "Add starter tags (Paycheck, Warranty, Summarize) or drop a file/note right away."
                        } else {
                            "Drop a file, snap a receipt, or share anything from another app to Plop."
                        },
                        action = if (tags.isEmpty()) {
                            {
                                Button(
                                    onClick = {
                                        seeding = true
                                        scope.launch {
                                            runCatching { repository.seedStarterTags() }
                                                .onSuccess { snackbarHostState.showSnackbar("Added ${it.size} starter tags.") }
                                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed.") }
                                            seeding = false
                                        }
                                    },
                                    enabled = !seeding,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Teal),
                                ) {
                                    Text(if (seeding) "Adding…" else "Add starter tags")
                                }
                            }
                        } else null,
                    )
                }
            }

            items(filteredJobs, key = { it.id }) { job ->
                val tag = job.resolvedTagId?.let { tagsById[it] }
                val title = job.files.firstOrNull()?.name
                    ?: job.note.takeIf { it.isNotBlank() }?.lineSequence()?.firstOrNull()
                    ?: "Note Plop"
                PondCard(onClick = { selectedJobId = job.id }) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusPill(job.status)
                        Text(Formatters.formatRelativeTime(job.created_utc), style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (job.note.isNotBlank() && job.files.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            job.note,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val slugLabel = tag?.name ?: job.tag_slug_snapshot
                        if (!slugLabel.isNullOrBlank()) {
                            TagChip(label = slugLabel, colorName = tag?.color)
                        }
                        VisibilityBadge(job.visibility)
                        if (job.files.size > 1) {
                            Text("${job.files.size} files", style = MaterialTheme.typography.bodySmall)
                        }
                        if (job.output_drops.isNotEmpty()) {
                            Text("· ${job.output_drops.size} output(s)", style = MaterialTheme.typography.bodySmall, color = PondColors.TealDark)
                        }
                    }
                    if (job.status == "failed" && !job.error_message.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(job.error_message, style = MaterialTheme.typography.bodySmall, color = PondColors.Rose, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    } else if (!job.result_summary.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(job.result_summary, style = MaterialTheme.typography.bodySmall, color = PondColors.MatchaDark, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }

    val selectedJob = selectedJobId?.let { id -> jobs.firstOrNull { it.id == id } }
    if (selectedJob != null) {
        JobDetailSheet(
            job = selectedJob,
            tag = selectedJob.resolvedTagId?.let { tagsById[it] },
            appUrls = account.appUrls,
            repository = repository,
            transcriber = transcriber,
            snackbarHostState = snackbarHostState,
            onOpenFile = { target ->
                selectedJobId = null
                onOpenFile(target)
            },
            onDismiss = { selectedJobId = null },
        )
    }

    if (showCompose) {
        ComposePlopSheet(
            tags = tags,
            staged = composeStaged,
            transcriber = transcriber,
            onAddFiles = { filePicker.launch(arrayOf("*/*")) },
            onRemoveFile = { target ->
                repository.stagedFiles.cleanupFiles(listOf(target))
                composeStaged = composeStaged.filterNot { it.localPath == target.localPath }
            },
            onCancel = {
                repository.stagedFiles.cleanupFiles(composeStaged)
                composeStaged = emptyList()
                showCompose = false
            },
            onSubmit = { tag, note, visibility ->
                scope.launch {
                    runCatching {
                        repository.enqueuePlop(tag, note, visibility, composeStaged)
                    }.onSuccess {
                        composeStaged = emptyList()
                        showCompose = false
                        snackbarHostState.showSnackbar("Plopped into the Pond!")
                    }.onFailure {
                        snackbarHostState.showSnackbar(it.message ?: "Failed to queue Plop.")
                    }
                }
            },
        )
    }
}

@Composable
private fun PendingOutboxCard(
    item: PendingPlopEntity,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    PondCard(
        containerColor = if (item.status == "failed") PondColors.RoseSoft else PondColors.TealSoft,
        borderColor = if (item.status == "failed") PondColors.Rose.copy(alpha = 0.4f) else PondColors.Teal.copy(alpha = 0.4f),
        contentPadding = 12.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusPill(item.status)
            Row {
                if (item.status == "failed" || item.status == "queued") {
                    TextButton(onClick = onRetry) { Text("Retry") }
                }
                TextButton(onClick = onDiscard) { Text("Discard", color = PondColors.Rose) }
            }
        }
        Text(
            item.note.ifBlank { item.tagSlugLabel?.let { "#$it upload" } ?: "Pending upload" },
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!item.errorMessage.isNullOrBlank()) {
            Text(item.errorMessage, style = MaterialTheme.typography.bodySmall, color = PondColors.Rose)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposePlopSheet(
    tags: List<TagRecord>,
    staged: List<StagedUploadFile>,
    transcriber: VoiceTranscriber,
    onAddFiles: () -> Unit,
    onRemoveFile: (StagedUploadFile) -> Unit,
    onCancel: () -> Unit,
    onSubmit: (TagRecord?, String, String) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedTagId by remember { mutableStateOf<String?>(tags.firstOrNull { it.pinned }?.id) }
    var note by remember { mutableStateOf("") }
    var visibility by remember(selectedTagId) {
        mutableStateOf(tags.firstOrNull { it.id == selectedTagId }?.default_visibility ?: "private")
    }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val selectedTag = tags.firstOrNull { it.id == selectedTagId }

    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = sheetState,
        containerColor = PondColors.Canvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Plop into the Pond", style = MaterialTheme.typography.headlineSmall)
            if (!errorMsg.isNullOrBlank()) InfoBanner(text = errorMsg!!, isError = true)

            if (staged.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (f in staged) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Icon(Icons.Rounded.Description, contentDescription = null, tint = PondColors.Teal, modifier = Modifier.size(16.dp))
                                Text("${f.name} (${Formatters.formatBytes(f.bytes)})", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(onClick = { onRemoveFile(f) }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Remove file", modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
            OutlinedButton(onClick = onAddFiles, shape = RoundedCornerShape(12.dp)) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(if (staged.isEmpty()) "Attach file(s) (optional)" else "Add another file", modifier = Modifier.padding(start = 4.dp))
            }

            if (tags.isNotEmpty()) {
                Text("Tag", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TagChip(label = "None", selected = selectedTagId == null, onClick = { selectedTagId = null })
                    for (t in tags) {
                        TagChip(
                            label = t.name,
                            colorName = t.color,
                            selected = selectedTagId == t.id,
                            onClick = { selectedTagId = t.id },
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Note", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
                VoiceMicButton(
                    ownerId = "compose-note",
                    transcriber = transcriber,
                    onTranscript = { note = appendDictation(note, it) },
                    onError = { errorMsg = it },
                )
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                placeholder = { Text("Extra context or instructions for this job…") },
                minLines = 2,
                maxLines = 6,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = visibility == "private", onClick = { visibility = "private" }, label = { Text("Private") })
                FilterChip(selected = visibility == "household", onClick = { visibility = "household" }, label = { Text("Household") })
            }

            Button(
                onClick = {
                    if (staged.isEmpty() && note.isBlank()) {
                        errorMsg = "Attach a file or enter a note."
                        return@Button
                    }
                    onSubmit(selectedTag, note, visibility)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) {
                Text("Plop into the Pond →")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JobDetailSheet(
    job: JobRecord,
    tag: TagRecord?,
    appUrls: Map<String, String>,
    repository: PlopRepository,
    transcriber: VoiceTranscriber,
    snackbarHostState: SnackbarHostState,
    onOpenFile: (FileViewerTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var editingNote by remember(job.id) { mutableStateOf(false) }
    var noteDraft by remember(job.id, job.note) { mutableStateOf(job.note) }
    var localErr by remember(job.id) { mutableStateOf<String?>(null) }
    var busy by remember(job.id) { mutableStateOf(false) }

    val reviewUrl = remember(appUrls, job.target_app, job.target_path) {
        Formatters.resolveReviewUrl(appUrls, job.target_app, job.target_path)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = PondColors.Canvas,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StatusPill(job.status)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val label = tag?.name ?: job.tag_slug_snapshot
                    if (!label.isNullOrBlank()) TagChip(label = label, colorName = tag?.color)
                    VisibilityBadge(job.visibility)
                }
            }

            if (!localErr.isNullOrBlank()) InfoBanner(text = localErr!!, isError = true)

            if (reviewUrl != null) {
                Button(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(reviewUrl)))
                        }.onFailure { localErr = "Could not open app URL." }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Koi),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Review in ${job.target_app?.replaceFirstChar { it.uppercase() } ?: "App"}", modifier = Modifier.padding(start = 6.dp))
                }
            } else if (!job.target_app.isNullOrBlank() && !job.target_path.isNullOrBlank()) {
                InfoBanner(
                    text = "Set the base URL for \"${job.target_app}\" under Safety → App URLs to open ${job.target_path} directly.",
                )
            }

            // Note (with inline edit while waiting)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Note", style = MaterialTheme.typography.titleMedium)
                if (job.status == "waiting" && !editingNote) {
                    TextButton(onClick = { editingNote = true }) { Text("Edit Note") }
                }
            }
            if (editingNote) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Update waiting job note", style = MaterialTheme.typography.bodySmall)
                    VoiceMicButton(
                        ownerId = "edit-job-note-${job.id}",
                        transcriber = transcriber,
                        onTranscript = { noteDraft = appendDictation(noteDraft, it) },
                        onError = { localErr = it },
                    )
                }
                OutlinedTextField(
                    value = noteDraft,
                    onValueChange = { noteDraft = it },
                    minLines = 2,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            busy = true
                            localErr = null
                            scope.launch {
                                runCatching { repository.updateJobNote(job.id, job.version, noteDraft.trim()) }
                                    .onSuccess { editingNote = false }
                                    .onFailure { localErr = it.message ?: "Could not update note." }
                                busy = false
                            }
                        },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                    ) { Text("Save Note") }
                    TextButton(onClick = {
                        noteDraft = job.note
                        editingNote = false
                    }) { Text("Cancel") }
                }
            } else {
                Text(job.note.ifBlank { "No note attached." }, style = MaterialTheme.typography.bodyMedium)
            }

            if (!job.result_summary.isNullOrBlank()) {
                PondCard(containerColor = PondColors.MatchaSoft, contentPadding = 12.dp) {
                    Text("Agent Summary", style = MaterialTheme.typography.labelMedium, color = PondColors.MatchaDark)
                    Spacer(Modifier.height(4.dp))
                    Text(job.result_summary, style = MaterialTheme.typography.bodyMedium)
                }
            }

            if (!job.error_message.isNullOrBlank()) {
                InfoBanner(text = job.error_message, isError = true)
            }

            if (job.files.isNotEmpty()) {
                Text("Uploaded Files (${job.files.size})", style = MaterialTheme.typography.titleMedium)
                for (file in job.files) {
                    PondCard(
                        contentPadding = 12.dp,
                        cornerRadius = 14.dp,
                        onClick = { onOpenFile(FileViewerTarget(isDrop = false, parentId = job.id, file = file)) },
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Description, contentDescription = null, tint = PondColors.Teal)
                            Text(file.name, modifier = Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Formatters.formatBytes(file.bytes), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (job.output_drops.isNotEmpty()) {
                Text("Agent Output Files", style = MaterialTheme.typography.titleMedium)
                for (drop in job.output_drops) {
                    PondCard(containerColor = PondColors.TealSoft.copy(alpha = 0.6f), contentPadding = 12.dp, cornerRadius = 14.dp) {
                        Text(drop.title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                        for (file in drop.files) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenFile(FileViewerTarget(isDrop = true, parentId = drop.id, file = file)) }
                                    .padding(top = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Description, contentDescription = null, tint = PondColors.TealDark, modifier = Modifier.size(16.dp))
                                Text(file.name, modifier = Modifier.weight(1f), color = PondColors.TealDark, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Formatters.formatBytes(file.bytes), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            if (job.instructions_snapshot.isNotBlank()) {
                PondCard(containerColor = PondColors.Well, contentPadding = 12.dp, cornerRadius = 14.dp) {
                    Text("Frozen Instructions Snapshot", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
                    Spacer(Modifier.height(4.dp))
                    Text(job.instructions_snapshot, style = MaterialTheme.typography.bodySmall)
                }
            }

            HorizontalDivider(color = PondColors.Border)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (job.status == "needs_review") {
                    Button(
                        onClick = {
                            scope.launch {
                                runCatching { repository.reviewDoneJob(job.id) }
                                    .onSuccess { onDismiss() }
                                    .onFailure { localErr = it.message }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                    ) {
                        Icon(Icons.Rounded.CheckCircleOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Mark Done", modifier = Modifier.padding(start = 4.dp))
                    }
                }
                if (job.status == "failed" || job.status == "cancelled") {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching { repository.retryJob(job.id) }
                                    .onSuccess { onDismiss() }
                                    .onFailure { localErr = it.message }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Retry", modifier = Modifier.padding(start = 4.dp))
                    }
                }
                if (job.status == "waiting" || job.status == "running") {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                runCatching { repository.cancelJob(job.id) }
                                    .onSuccess { onDismiss() }
                                    .onFailure { localErr = it.message }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Cancel") }
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = {
                    scope.launch {
                        runCatching { repository.deleteJob(job.id) }
                            .onSuccess {
                                onDismiss()
                                val res = snackbarHostState.showSnackbar(
                                    message = "Deleted job",
                                    actionLabel = "Undo",
                                    duration = SnackbarDuration.Short,
                                )
                                if (res == SnackbarResult.ActionPerformed) {
                                    runCatching { repository.restoreJob(job.id) }
                                }
                            }
                            .onFailure { localErr = it.message }
                    }
                }) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete job", tint = PondColors.Rose)
                }
            }
        }
    }
}
