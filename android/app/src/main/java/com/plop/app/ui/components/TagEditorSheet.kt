package com.plop.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plop.app.data.model.Formatters
import com.plop.app.data.model.TagRecord
import com.plop.app.data.model.TagWrite
import com.plop.app.ui.theme.PlopTagColorOptions
import com.plop.app.ui.theme.PondColors
import com.plop.app.ui.theme.tagColor
import com.plop.app.voice.VoiceTranscriber
import kotlinx.coroutines.launch

/**
 * Shared Tag create/edit modal used by both TagsScreen and SharePlopActivity.
 * Keeps Saved Instructions (sent to agent) visibly distinct from Personal Notes (human-only),
 * with an Inspect Agent Payload preview.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TagEditorSheet(
    existing: TagRecord?,
    transcriber: VoiceTranscriber,
    onDismiss: () -> Unit,
    onSave: suspend (TagWrite, existingId: String?, expectedVersion: Int?) -> Result<TagRecord>,
    onSeedStarterTags: (suspend () -> Result<List<TagRecord>>)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var slug by remember(existing) { mutableStateOf(existing?.slug.orEmpty()) }
    var slugTouched by remember(existing) { mutableStateOf(existing != null) }
    var color by remember(existing) { mutableStateOf(existing?.color ?: "emerald") }
    var icon by remember(existing) { mutableStateOf(existing?.icon ?: "tag") }
    var defaultVisibility by remember(existing) { mutableStateOf(existing?.default_visibility ?: "private") }
    var targetApp by remember(existing) { mutableStateOf(existing?.target_app.orEmpty()) }
    var skillHint by remember(existing) { mutableStateOf(existing?.skill_hint.orEmpty()) }
    var expectsReview by remember(existing) { mutableStateOf(existing?.expects_review ?: false) }
    var autoExpireDays by remember(existing) { mutableStateOf(existing?.auto_expire_days?.toString().orEmpty()) }
    var pinned by remember(existing) { mutableStateOf(existing?.pinned ?: true) }
    var instructions by remember(existing) { mutableStateOf(existing?.instructions.orEmpty()) }
    var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }

    var inspectPayload by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var seeding by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val iconChoices = listOf("tag", "wallet", "shield", "file-text", "receipt", "home", "briefcase", "sparkles")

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
                Text(
                    text = if (existing == null) "New Tag" else "Edit Tag",
                    style = MaterialTheme.typography.headlineSmall,
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close")
                }
            }

            if (existing == null && onSeedStarterTags != null) {
                PondCard(containerColor = PondColors.Well, contentPadding = 12.dp, cornerRadius = 14.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Add #paycheck, #warranty, and #summarize",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                        )
                        OutlinedButton(
                            onClick = {
                                seeding = true
                                errorMsg = null
                                scope.launch {
                                    val res = onSeedStarterTags()
                                    seeding = false
                                    res.onSuccess { onDismiss() }
                                        .onFailure { errorMsg = it.message ?: "Failed to add starter tags." }
                                }
                            },
                            enabled = !saving && !seeding,
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Text(if (seeding) "Adding…" else "Add Starter Tags", fontSize = 12.sp)
                        }
                    }
                }
            }

            if (!errorMsg.isNullOrBlank()) {
                InfoBanner(text = errorMsg!!, isError = true)
            }

            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    if (!slugTouched) slug = Formatters.slugify(it)
                },
                label = { Text("Name") },
                placeholder = { Text("e.g. Paycheck") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            OutlinedTextField(
                value = slug,
                onValueChange = {
                    slugTouched = true
                    slug = Formatters.slugify(it)
                },
                label = { Text("Slug") },
                placeholder = { Text("paycheck") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Text("Color", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((key, label) in PlopTagColorOptions) {
                    val selected = color == key
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (selected) tagColor(key) else PondColors.Surface)
                            .border(1.25.dp, if (selected) tagColor(key) else PondColors.Border, CircleShape)
                            .clickable { color = key }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (selected) Color.White else tagColor(key)),
                        )
                        Text(
                            label,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) Color.White else PondColors.Ink,
                        )
                    }
                }
            }

            Text("Icon", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (opt in iconChoices) {
                    FilterChip(
                        selected = icon == opt,
                        onClick = { icon = opt },
                        label = { Text(opt, fontSize = 12.sp) },
                    )
                }
            }

            // Saved Instructions (sent to agent)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Saved Instructions", style = MaterialTheme.typography.titleMedium)
                    Text("Sent to your agent & frozen onto each job", style = MaterialTheme.typography.bodySmall)
                }
                VoiceMicButton(
                    ownerId = "tag-instructions-${existing?.id ?: "new"}",
                    transcriber = transcriber,
                    onTranscript = { instructions = appendDictation(instructions, it) },
                    onError = { errorMsg = it },
                )
            }
            OutlinedTextField(
                value = instructions,
                onValueChange = { instructions = it },
                placeholder = { Text("What should the agent extract, check, or file?") },
                minLines = 3,
                maxLines = 8,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            // Personal Notes (human-only)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Personal Notes", style = MaterialTheme.typography.titleMedium)
                    Text("Human-only — never sent to agents", style = MaterialTheme.typography.bodySmall)
                }
                VoiceMicButton(
                    ownerId = "tag-notes-${existing?.id ?: "new"}",
                    transcriber = transcriber,
                    onTranscript = { notes = appendDictation(notes, it) },
                    onError = { errorMsg = it },
                )
            }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                placeholder = { Text("Reminders just for you (never leaves Plop)") },
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Default visibility:", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted, modifier = Modifier.align(Alignment.CenterVertically))
                FilterChip(
                    selected = defaultVisibility == "private",
                    onClick = { defaultVisibility = "private" },
                    label = { Text("Private") },
                )
                FilterChip(
                    selected = defaultVisibility == "household",
                    onClick = { defaultVisibility = "household" },
                    label = { Text("Household") },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = targetApp,
                    onValueChange = { targetApp = it.lowercase() },
                    label = { Text("Target App") },
                    placeholder = { Text("fiatlife") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                )
                OutlinedTextField(
                    value = skillHint,
                    onValueChange = { skillHint = it },
                    label = { Text("Skill Hint") },
                    placeholder = { Text("fiatlife-paycheck") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                )
            }

            OutlinedTextField(
                value = autoExpireDays,
                onValueChange = { raw -> autoExpireDays = raw.filter { it.isDigit() } },
                label = { Text("Auto-expire days (optional, empty = manual)") },
                placeholder = { Text("Keep until I delete") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Expects human review", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                    Text("Prompt agent to leave job in Needs Review", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = expectsReview, onCheckedChange = { expectsReview = it })
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Pin to Share Sheet", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium))
                    Text("Show first when sharing files from other apps", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = pinned, onCheckedChange = { pinned = it })
            }

            TextButton(onClick = { inspectPayload = !inspectPayload }) {
                Text(if (inspectPayload) "Hide Agent Payload" else "Inspect Agent Payload")
            }

            if (inspectPayload) {
                PondCard(containerColor = PondColors.Well, contentPadding = 12.dp) {
                    Text(
                        text = buildString {
                            appendLine("{")
                            appendLine("  \"tag_slug_snapshot\": \"${slug.ifBlank { Formatters.slugify(name) }}\",")
                            appendLine("  \"skill_hint_snapshot\": ${if (skillHint.isBlank()) "null" else "\"${skillHint.trim()}\""},")
                            appendLine("  \"target_app\": ${if (targetApp.isBlank()) "null" else "\"${targetApp.trim()}\""},")
                            appendLine("  \"instructions_snapshot\": \"${instructions.trim().replace("\"", "\\\"").replace("\n", "\\n")}\"")
                            appendLine("}")
                            append("// Personal Notes are stripped and NEVER sent to agents.")
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = PondColors.Ink,
                    )
                }
            }

            Spacer(Modifier.height(4.dp))

            Button(
                onClick = {
                    val cleanName = name.trim()
                    val cleanSlug = slug.trim().ifBlank { Formatters.slugify(cleanName) }
                    if (cleanName.isEmpty() || cleanSlug.isEmpty()) {
                        errorMsg = "Enter a tag name."
                        return@Button
                    }
                    val expireInt = autoExpireDays.toIntOrNull()?.takeIf { it > 0 }
                    val payload = TagWrite(
                        slug = cleanSlug,
                        name = cleanName,
                        icon = icon,
                        color = color,
                        instructions = instructions.trim(),
                        notes = notes.trim(),
                        default_visibility = defaultVisibility,
                        visibility = defaultVisibility,
                        target_app = targetApp.trim().ifEmpty { null },
                        skill_hint = skillHint.trim().ifEmpty { null },
                        expects_review = expectsReview,
                        auto_expire_days = expireInt,
                        pinned = pinned,
                        sort_order = existing?.sort_order ?: 100,
                    )
                    saving = true
                    errorMsg = null
                    scope.launch {
                        val res = onSave(payload, existing?.id, existing?.version)
                        saving = false
                        res.onSuccess { onDismiss() }
                            .onFailure { errorMsg = it.message ?: "Failed to save tag." }
                    }
                },
                enabled = !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) {
                Text(if (saving) "Saving…" else if (existing == null) "Create Tag" else "Save Changes")
            }
        }
    }
}
