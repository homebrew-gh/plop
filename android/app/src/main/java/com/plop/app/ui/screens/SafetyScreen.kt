package com.plop.app.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PauseCircleOutline
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.plop.app.data.api.OnboardingCopy
import com.plop.app.data.model.AgentWebhook
import com.plop.app.data.model.Formatters
import com.plop.app.data.model.MintedToken
import com.plop.app.data.repo.PlopRepository
import com.plop.app.ui.components.InfoBanner
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.components.SectionHeader
import com.plop.app.ui.components.VoiceMicButton
import com.plop.app.ui.theme.PondColors
import com.plop.app.voice.VoiceTranscriber
import kotlinx.coroutines.launch

@Composable
fun SafetyScreen(
    repository: PlopRepository,
    transcriber: VoiceTranscriber,
    snackbarHostState: SnackbarHostState,
    onChangeAddress: () -> Unit = {},
) {
    val account by repository.account.collectAsState()
    val tags by repository.tags.collectAsState()
    val policies by repository.policies.collectAsState()
    val webhooks by repository.webhooks.collectAsState()
    val pendingPlops by repository.pendingPlops.collectAsState()
    val transcribeEnabled by repository.transcribeEnabled.collectAsState()
    val clipboard = LocalClipboardManager.current
    val autofillManager = LocalAutofillManager.current
    val scope = rememberCoroutineScope()

    val whisperStatus = remember { transcriber.status() }
    var micTestResult by remember { mutableStateOf<String?>(null) }
    var micTestError by remember { mutableStateOf<String?>(null) }
    var confirmSignOut by remember { mutableStateOf(false) }

    // Mint agent state
    var showMintDialog by remember { mutableStateOf(false) }
    var mintedReveal by remember { mutableStateOf<MintedToken?>(null) }

    // Webhook state
    val workerPolicies = remember(policies) { policies.filter { it.mode == "worker" } }
    var showWebhookDialog by remember { mutableStateOf(false) }
    var editingWebhook by remember { mutableStateOf<AgentWebhook?>(null) }
    var webhookInitialEnabled by remember { mutableStateOf(true) }
    var deleteWebhookTarget by remember { mutableStateOf<AgentWebhook?>(null) }
    var deleteWebhookPassword by remember { mutableStateOf("") }

    // Option A App URLs state
    val appUrlEntries = remember(account.appUrls) {
        mutableStateListOf<Pair<String, String>>().apply {
            if (account.appUrls.isEmpty()) {
                add("fiatlife" to "")
                add("cypherlog" to "")
            } else {
                account.appUrls.forEach { (k, v) -> add(k to v) }
            }
        }
    }

    // Account profile state
    var displayName by remember(account.displayName) { mutableStateOf(account.displayName) }
    var curPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            SectionHeader(
                title = "Safety & Controls",
                subtitle = "Agents hold their own scoped keys — Plop stores zero external app credentials",
            )
        }

        item {
            InfoBanner(
                text = "Zero-key airlock: Plop never stores FiatLife, CypherLog, or cloud drive credentials. Every agent token is scoped to worker or drop-only mode.",
                icon = Icons.Rounded.Shield,
                isSuccess = true,
            )
        }

        // On-Device Whisper status card
        item {
            PondCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("On-Device Voice (whisper.cpp)", style = MaterialTheme.typography.titleMedium)
                        Text(
                            when {
                                whisperStatus.onDeviceReady ->
                                    "Bundled locally · ${Formatters.formatBytes(whisperStatus.modelSizeBytes)} · audio stays in RAM"
                                transcribeEnabled ->
                                    "Model absent in this build · using server dictation fallback"
                                else ->
                                    "Native=${whisperStatus.nativeLoaded}, Model=${whisperStatus.modelBundled}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    VoiceMicButton(
                        ownerId = "safety-mic-test",
                        transcriber = transcriber,
                        label = "Test Mic",
                        onTranscript = {
                            micTestError = null
                            micTestResult = it
                        },
                        onError = { micTestError = it },
                    )
                }
                if (!micTestError.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    InfoBanner(text = micTestError!!, icon = Icons.Rounded.Mic, isError = true)
                }
                if (!micTestResult.isNullOrBlank()) {
                    Spacer(Modifier.height(8.dp))
                    PondCard(containerColor = PondColors.Well, contentPadding = 10.dp, cornerRadius = 12.dp) {
                        Text("Heard: \"$micTestResult\"", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Connected Agents
        item {
            PondCard {
                SectionHeader(
                    title = "Connected Agents (${policies.size})",
                    subtitle = "Mint scoped worker or isolated drop-only tokens",
                    trailing = {
                        Button(
                            onClick = { showMintDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) { Text("Mint Key") }
                    },
                )
                Spacer(Modifier.height(10.dp))
                if (mintedReveal != null) {
                    val tok = mintedReveal!!
                    PondCard(containerColor = PondColors.AmberSoft, contentPadding = 12.dp, cornerRadius = 14.dp) {
                        Text("Copy this key now — shown once:", style = MaterialTheme.typography.labelMedium, color = PondColors.Amber)
                        Spacer(Modifier.height(4.dp))
                        Text(tok.token.orEmpty(), fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(tok.token.orEmpty()))
                                scope.launch { snackbarHostState.showSnackbar("Copied token.") }
                            }) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null)
                                Text("Copy", modifier = Modifier.padding(start = 4.dp))
                            }
                            val snippet = "PLOP_URL=${account.address} PLOP_TOKEN=${tok.token.orEmpty()}"
                            OutlinedButton(onClick = {
                                clipboard.setText(AnnotatedString(snippet))
                                scope.launch { snackbarHostState.showSnackbar("Copied env snippet.") }
                            }) { Text("Copy Env") }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = { mintedReveal = null }) { Text("Hide") }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                if (policies.isEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "No agents connected yet. Mint a scoped key for a worker or drop-only agent.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Button(
                            onClick = { showMintDialog = true },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                        ) { Text("Mint an agent key") }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (policy in policies) {
                            HorizontalDivider(color = PondColors.Border)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(policy.label.ifBlank { policy.token_id.take(8) }, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${policy.mode} · seen ${Formatters.formatRelativeTime(policy.last_seen_utc)}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    OutlinedButton(
                                        onClick = {
                                            val next = if (policy.mode == "worker") "drop_only" else "worker"
                                            scope.launch {
                                                runCatching { repository.switchPolicyMode(policy.token_id, next) }
                                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed.") }
                                            }
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(if (policy.mode == "worker") "→ drop_only" else "→ worker", fontSize = 11.sp)
                                    }
                                    IconButton(onClick = {
                                        scope.launch {
                                            runCatching { repository.revokeAgent(policy.token_id) }
                                                .onSuccess { snackbarHostState.showSnackbar("Revoked ${policy.label}.") }
                                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Revoke failed.") }
                                        }
                                    }) {
                                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Revoke", tint = PondColors.Rose)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Wake Webhooks
        item {
            PondCard {
                SectionHeader(
                    title = "Wake Webhooks (${webhooks.size})",
                    subtitle = "Ping Hermes when a job lands (password step-up required)",
                    trailing = {
                        OutlinedButton(
                            onClick = {
                                editingWebhook = null
                                webhookInitialEnabled = true
                                showWebhookDialog = true
                            },
                            enabled = workerPolicies.isNotEmpty(),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        ) { Text("Add") }
                    },
                )
                Spacer(Modifier.height(8.dp))
                if (webhooks.isEmpty()) {
                    Text(
                        if (workerPolicies.isEmpty()) "Mint a worker agent key first to attach a wake webhook."
                        else "No wake webhooks configured.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (wh in webhooks) {
                            HorizontalDivider(color = PondColors.Border)
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "${wh.label} ${if (wh.enabled) "" else "(Paused)"}",
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(wh.url, style = MaterialTheme.typography.bodySmall)
                                        if (!wh.last_status.isNullOrBlank()) {
                                            Text("Last: ${wh.last_status} · ${Formatters.formatRelativeTime(wh.last_ping_utc)}", style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                    Row {
                                        IconButton(onClick = {
                                            editingWebhook = wh
                                            webhookInitialEnabled = !wh.enabled
                                            showWebhookDialog = true
                                        }) {
                                            Icon(
                                                if (wh.enabled) Icons.Rounded.PauseCircleOutline else Icons.Rounded.PlayCircleOutline,
                                                contentDescription = if (wh.enabled) "Pause webhook" else "Resume webhook",
                                            )
                                        }
                                        IconButton(onClick = {
                                            editingWebhook = wh
                                            webhookInitialEnabled = wh.enabled
                                            showWebhookDialog = true
                                        }) {
                                            Icon(Icons.Rounded.Edit, contentDescription = "Edit webhook")
                                        }
                                        IconButton(onClick = {
                                            deleteWebhookTarget = wh
                                            deleteWebhookPassword = ""
                                        }) {
                                            Icon(Icons.Rounded.DeleteOutline, contentDescription = "Delete webhook", tint = PondColors.Rose)
                                        }
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            runCatching { repository.pingWebhook(wh.id) }
                                                .onSuccess { snackbarHostState.showSnackbar("Ping: ${it.status}") }
                                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Ping failed.") }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("Send Test Ping", fontSize = 12.sp) }
                            }
                        }
                    }
                }
            }
        }

        // Option A App URLs
        item {
            PondCard {
                Text("App Review URLs (Option A)", style = MaterialTheme.typography.titleMedium)
                Text("Used to turn relative target_path links into tap-to-review buttons.", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    appUrlEntries.forEachIndexed { idx, (k, v) ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = k,
                                onValueChange = { appUrlEntries[idx] = it.lowercase() to v },
                                label = { Text("App") },
                                singleLine = true,
                                modifier = Modifier.weight(0.38f),
                                shape = RoundedCornerShape(12.dp),
                            )
                            OutlinedTextField(
                                value = v,
                                onValueChange = { appUrlEntries[idx] = k to it },
                                label = { Text("Base URL") },
                                placeholder = { Text("https://fiatlife.local") },
                                singleLine = true,
                                modifier = Modifier.weight(0.62f),
                                shape = RoundedCornerShape(12.dp),
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { appUrlEntries.add("" to "") }, shape = RoundedCornerShape(12.dp)) {
                            Text("Add Row")
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    val map = appUrlEntries.associate { it.first.trim() to it.second.trim() }
                                    runCatching { repository.saveAppUrls(map) }
                                        .onSuccess { snackbarHostState.showSnackbar("Saved App URLs.") }
                                        .onFailure { snackbarHostState.showSnackbar(it.message ?: "Save failed.") }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                        ) { Text("Save URLs") }
                    }
                }
            }
        }

        // Account Card
        item {
            PondCard {
                Text("Account", style = MaterialTheme.typography.titleMedium)
                Text("${account.username} @ ${account.address}", style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = onChangeAddress,
                    shape = RoundedCornerShape(12.dp),
                ) { Text("Change server address") }
                if (account.households.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    Text("Household", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (h in account.households) {
                            FilterChip(
                                selected = h.slug == account.householdSlug,
                                onClick = { scope.launch { repository.switchHousehold(h.slug) } },
                                label = { Text(h.title.ifBlank { h.slug }) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            runCatching { repository.updateDisplayName(displayName) }
                                .onSuccess { snackbarHostState.showSnackbar("Updated display name.") }
                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed.") }
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                ) { Text("Save Display Name") }

                Spacer(Modifier.height(10.dp))
                HorizontalDivider(color = PondColors.Border)
                Spacer(Modifier.height(10.dp))
                Text("Change Password", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
                Spacer(Modifier.height(4.dp))
                Text(OnboardingCopy.CHANGE_PASSWORD_WARNING, style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = curPassword,
                    onValueChange = { curPassword = it },
                    label = { Text("Current Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentType = ContentType.Password },
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it },
                    label = { Text("New Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics { contentType = ContentType.NewPassword },
                    shape = RoundedCornerShape(12.dp),
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            if (curPassword.isBlank() || newPassword.length < 8) {
                                scope.launch { snackbarHostState.showSnackbar("Enter current password and a new password (8+ chars).") }
                                return@OutlinedButton
                            }
                            scope.launch {
                                runCatching { repository.changePassword(curPassword, newPassword) }
                                    .onSuccess {
                                        autofillManager?.commit()
                                        curPassword = ""
                                        newPassword = ""
                                        snackbarHostState.showSnackbar("Password updated.")
                                    }
                                    .onFailure { snackbarHostState.showSnackbar(it.message ?: "Failed.") }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                    ) { Text("Update Password") }
                    Spacer(Modifier.weight(1f))
                    Button(
                        onClick = {
                            if (pendingPlops.isNotEmpty()) {
                                confirmSignOut = true
                            } else {
                                scope.launch { repository.signOut() }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PondColors.Rose),
                    ) { Text("Sign Out") }
                }
            }
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Discard unsent changes?") },
            text = {
                Text(
                    "You have ${pendingPlops.size} unsent item(s) waiting to upload. Signing out will discard them.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmSignOut = false
                        scope.launch { repository.signOut() }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Rose),
                ) { Text("Discard and sign out") }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") }
            },
        )
    }

    if (showMintDialog) {
        MintAgentDialog(
            tags = tags,
            onDismiss = { showMintDialog = false },
            onMint = { label, mode, allowAll, selectedIds, vis ->
                scope.launch {
                    runCatching {
                        repository.mintAgentToken(label, mode, "api", allowAll, selectedIds, vis)
                    }.onSuccess {
                        mintedReveal = it
                        showMintDialog = false
                    }.onFailure {
                        snackbarHostState.showSnackbar(it.message ?: "Failed to mint token.")
                    }
                }
            },
        )
    }

    if (showWebhookDialog) {
        WebhookDialog(
            existing = editingWebhook,
            workerPolicies = workerPolicies,
            initialEnabled = webhookInitialEnabled,
            onDismiss = { showWebhookDialog = false },
            onSave = { agentTokenId, label, url, secret, enabled, password ->
                scope.launch {
                    val res = runCatching {
                        if (editingWebhook == null) {
                            repository.createWebhook(agentTokenId, label, url, secret, password)
                        } else {
                            repository.updateWebhook(
                                editingWebhook!!.id,
                                label,
                                url,
                                enabled,
                                secret.ifBlank { null },
                                password,
                            )
                        }
                    }
                    res.onSuccess { showWebhookDialog = false }
                        .onFailure { snackbarHostState.showSnackbar(it.message ?: "Webhook save failed.") }
                }
            },
        )
    }

    if (deleteWebhookTarget != null) {
        val wh = deleteWebhookTarget!!
        AlertDialog(
            onDismissRequest = { deleteWebhookTarget = null },
            title = { Text("Delete \"${wh.label}\"?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Confirm your password to remove this wake webhook.")
                    OutlinedTextField(
                        value = deleteWebhookPassword,
                        onValueChange = { deleteWebhookPassword = it },
                        label = { Text("Current Password") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        scope.launch {
                            runCatching { repository.deleteWebhook(wh.id, deleteWebhookPassword) }
                                .onSuccess { deleteWebhookTarget = null }
                                .onFailure { snackbarHostState.showSnackbar(it.message ?: "Delete failed.") }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Rose),
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deleteWebhookTarget = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun MintAgentDialog(
    tags: List<com.plop.app.data.model.TagRecord>,
    onDismiss: () -> Unit,
    onMint: (label: String, mode: String, allowAllTags: Boolean, selectedTagIds: List<String>, visibilities: List<String>) -> Unit,
) {
    var label by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("worker") }
    var allowAll by remember { mutableStateOf(true) }
    val selectedTags = remember { mutableStateListOf<String>() }
    var allowHousehold by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mint Agent Key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Label") },
                    placeholder = { Text("Hermes Desktop / Gemini Drop") },
                    singleLine = true,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == "worker", onClick = { mode = "worker" }, label = { Text("worker") })
                    FilterChip(selected = mode == "drop_only", onClick = { mode = "drop_only" }, label = { Text("drop_only") })
                }
                if (mode == "worker") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allowAll, onCheckedChange = { allowAll = it })
                        Text("Allow all tags")
                    }
                    if (!allowAll) {
                        for (t in tags) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = t.id in selectedTags,
                                    onCheckedChange = { on -> if (on) selectedTags.add(t.id) else selectedTags.remove(t.id) },
                                )
                                Text(t.name)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = allowHousehold, onCheckedChange = { allowHousehold = it })
                    Text("Include household visibility")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val vis = if (allowHousehold) listOf("private", "household") else listOf("private")
                    onMint(label.ifBlank { if (mode == "worker") "Hermes" else "Drop Agent" }, mode, allowAll, selectedTags.toList(), vis)
                },
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) { Text("Mint") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun WebhookDialog(
    existing: AgentWebhook?,
    workerPolicies: List<com.plop.app.data.model.AgentPolicy>,
    initialEnabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (agentTokenId: String, label: String, url: String, secret: String, enabled: Boolean, password: String) -> Unit,
) {
    var selectedTokenId by remember(existing, workerPolicies) {
        mutableStateOf(existing?.agent_token_id ?: workerPolicies.firstOrNull()?.token_id.orEmpty())
    }
    var label by remember(existing) { mutableStateOf(existing?.label.orEmpty()) }
    var url by remember(existing) { mutableStateOf(existing?.url.orEmpty()) }
    var secret by remember(existing) { mutableStateOf("") }
    var enabled by remember(existing, initialEnabled) { mutableStateOf(initialEnabled) }
    var password by remember { mutableStateOf("") }

    val secretValid = if (existing == null) secret.trim().length >= 8 else (secret.isBlank() || secret.trim().length >= 8)
    val canSave = selectedTokenId.isNotBlank() && label.isNotBlank() && url.isNotBlank() && secretValid && password.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    existing == null -> "Add Wake Webhook"
                    initialEnabled != existing.enabled -> if (initialEnabled) "Resume Wake Webhook" else "Pause Wake Webhook"
                    else -> "Edit Wake Webhook"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (existing == null && workerPolicies.size > 1) {
                    Text("Worker Agent", style = MaterialTheme.typography.labelMedium, color = PondColors.Muted)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (w in workerPolicies) {
                            FilterChip(
                                selected = selectedTokenId == w.token_id,
                                onClick = { selectedTokenId = w.token_id },
                                label = { Text(w.label.ifBlank { w.token_id.take(8) }) },
                            )
                        }
                    }
                }
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Label") }, singleLine = true)
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL") }, placeholder = { Text("http://hermes.lan:8765/wake") }, singleLine = true)
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (existing == null) "HMAC Secret (8+ chars)" else "New Secret (optional, 8+ chars)") },
                    isError = !secretValid && secret.isNotEmpty(),
                    singleLine = true,
                )
                if (existing != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("Enabled")
                        Switch(checked = enabled, onCheckedChange = { enabled = it })
                    }
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Current Password (step-up)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedTokenId, label.trim(), url.trim(), secret.trim(), enabled, password) },
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
