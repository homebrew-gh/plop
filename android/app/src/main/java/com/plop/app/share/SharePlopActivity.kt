package com.plop.app.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.plop.app.MainActivity
import com.plop.app.PlopApp
import com.plop.app.PlopContainer
import com.plop.app.data.model.Formatters
import com.plop.app.data.model.StagedUploadFile
import com.plop.app.ui.components.InfoBanner
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.components.TagChip
import com.plop.app.ui.components.TagEditorSheet
import com.plop.app.ui.components.VoiceMicButton
import com.plop.app.ui.components.WorkerPresenceChip
import com.plop.app.ui.components.appendDictation
import com.plop.app.ui.theme.PondColors
import com.plop.app.ui.theme.PondCourierTheme
import kotlinx.coroutines.launch

/**
 * Translucent Android Share Sheet receiver for ACTION_SEND and ACTION_SEND_MULTIPLE.
 * Copies incoming content:// URIs immediately into app-private outbox storage, lets the user
 * pick/create a tag and dictate a note with on-device Whisper, then hands off to Room + WorkManager.
 */
class SharePlopActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as PlopApp).container
        val uris = extractUris(intent)
        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()

        setContent {
            PondCourierTheme {
                SharePlopSheetHost(
                    container = container,
                    initialUris = uris,
                    initialText = sharedText,
                    onOpenApp = {
                        startActivity(Intent(this, MainActivity::class.java))
                        finish()
                    },
                    onDone = { toast ->
                        if (!toast.isNullOrBlank()) {
                            Toast.makeText(this, toast, Toast.LENGTH_SHORT).show()
                        }
                        finish()
                    },
                )
            }
        }
    }

    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                val single: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(single)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
                }
            }
            else -> emptyList()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SharePlopSheetHost(
    container: PlopContainer,
    initialUris: List<Uri>,
    initialText: String,
    onOpenApp: () -> Unit,
    onDone: (String?) -> Unit,
) {
    val repo = container.repository
    val transcriber = container.voiceTranscriber
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val account by repo.account.collectAsState()
    val tags by repo.tags.collectAsState()
    val policies by repo.policies.collectAsState()

    var staged by remember { mutableStateOf<List<StagedUploadFile>>(emptyList()) }
    var note by remember { mutableStateOf(initialText) }
    var selectedTagId by remember { mutableStateOf<String?>(null) }
    var visibility by remember { mutableStateOf("private") }
    var showInstructions by remember { mutableStateOf(false) }
    var showNewTag by remember { mutableStateOf(false) }
    var staging by remember { mutableStateOf(initialUris.isNotEmpty()) }
    var submitting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(account.signedIn) {
        if (account.signedIn) {
            repo.refreshAll(forceFull = false)
        }
    }

    LaunchedEffect(initialUris) {
        if (initialUris.isEmpty()) return@LaunchedEffect
        staging = true
        runCatching { repo.stagedFiles.stageUris(initialUris) }
            .onSuccess { staged = it }
            .onFailure { errorMsg = it.message ?: "Could not read shared file(s)." }
        staging = false
    }

    LaunchedEffect(tags) {
        if (selectedTagId == null && tags.isNotEmpty()) {
            val firstPinned = tags.firstOrNull { it.pinned } ?: tags.first()
            selectedTagId = firstPinned.id
            visibility = firstPinned.default_visibility
        }
    }

    val addPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { repo.stagedFiles.stageUris(uris) }
                .onSuccess { staged = staged + it }
                .onFailure { errorMsg = it.message ?: "Could not attach file(s)." }
        }
    }

    val selectedTag = tags.firstOrNull { it.id == selectedTagId }

    ModalBottomSheet(
        onDismissRequest = {
            repo.stagedFiles.cleanupFiles(staged)
            onDone(null)
        },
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
                Text("Plop to Agent", style = MaterialTheme.typography.headlineSmall)
                WorkerPresenceChip(policies = policies)
            }

            if (!account.signedIn) {
                InfoBanner(text = "Sign in to your Plop server first before sharing files.", isError = true)
                Button(
                    onClick = onOpenApp,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                ) { Text("Open Plop to Sign In") }
                return@Column
            }

            if (!errorMsg.isNullOrBlank()) {
                InfoBanner(text = errorMsg!!, isError = true)
            }

            // Staged files
            if (staging) {
                Text("Staging shared file(s)…", style = MaterialTheme.typography.bodySmall)
            } else if (staged.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (f in staged) {
                        PondCard(contentPadding = 10.dp, cornerRadius = 12.dp) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.Description, contentDescription = null, tint = PondColors.Teal, modifier = Modifier.size(18.dp))
                                Text(
                                    "${f.name} · ${Formatters.formatBytes(f.bytes)}",
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium, color = PondColors.Ink),
                                )
                                IconButton(
                                    onClick = {
                                        repo.stagedFiles.cleanupFiles(listOf(f))
                                        staged = staged.filterNot { it.localPath == f.localPath }
                                    },
                                    modifier = Modifier.size(24.dp),
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Remove", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { addPicker.launch(arrayOf("*/*")) },
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Text(if (staged.isEmpty()) "Add file" else "+ Add file", modifier = Modifier.padding(start = 4.dp))
            }

            // Tag selector + inline + New tag
            Text("Tag", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val orderedTags = remember(tags) {
                    tags.sortedWith(compareByDescending<com.plop.app.data.model.TagRecord> { it.pinned }.thenBy { it.sort_order })
                }
                for (t in orderedTags) {
                    TagChip(
                        label = t.name,
                        colorName = t.color,
                        selected = selectedTagId == t.id,
                        onClick = {
                            selectedTagId = t.id
                            visibility = t.default_visibility
                        },
                    )
                }
                TagChip(label = "None", selected = selectedTagId == null, onClick = { selectedTagId = null })
                OutlinedButton(
                    onClick = { showNewTag = true },
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("+ New tag")
                }
            }

            // Collapsible saved instructions preview
            if (selectedTag != null && selectedTag.instructions.isNotBlank()) {
                PondCard(
                    containerColor = PondColors.Well,
                    contentPadding = 10.dp,
                    cornerRadius = 12.dp,
                    modifier = Modifier.clickable { showInstructions = !showInstructions },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Instructions preview (${selectedTag.name})",
                            style = MaterialTheme.typography.labelMedium,
                            color = PondColors.Muted,
                        )
                        Icon(
                            if (showInstructions) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            tint = PondColors.Muted,
                        )
                    }
                    if (showInstructions) {
                        Spacer(Modifier.height(4.dp))
                        Text(selectedTag.instructions, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Note + Voice dictation
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Note", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
                VoiceMicButton(
                    ownerId = "share-note",
                    transcriber = transcriber,
                    onTranscript = { note = appendDictation(note, it) },
                    onError = { errorMsg = it },
                )
            }
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                placeholder = { Text("Add context or dictate a quick note…") },
                minLines = 2,
                maxLines = 5,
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
                    submitting = true
                    errorMsg = null
                    scope.launch {
                        runCatching {
                            repo.enqueuePlop(selectedTag, note, visibility, staged)
                        }.onSuccess {
                            onDone("Plopped into the Pond!")
                        }.onFailure {
                            submitting = false
                            errorMsg = it.message ?: "Failed to queue Plop."
                        }
                    }
                },
                enabled = !staging && !submitting,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) {
                Text(if (submitting) "Queueing…" else "Plop into the Pond →")
            }
        }
    }

    if (showNewTag) {
        TagEditorSheet(
            existing = null,
            transcriber = transcriber,
            onDismiss = { showNewTag = false },
            onSave = { write, _, _ ->
                runCatching {
                    val created = repo.createTag(write)
                    selectedTagId = created.id
                    visibility = created.default_visibility
                    created
                }
            },
        )
    }
}
