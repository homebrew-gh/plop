package com.plop.app.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.plop.app.BuildConfig
import com.plop.app.R
import com.plop.app.data.api.OnboardingCopy
import com.plop.app.data.api.PlopHttp
import com.plop.app.data.api.ScanResult
import com.plop.app.data.api.ServerAddressParser
import com.plop.app.data.model.AccountState
import com.plop.app.data.repo.PlopRepository
import com.plop.app.data.repo.ServerProbeResult
import com.plop.app.data.repo.SignInOutcome
import com.plop.app.ui.components.InfoBanner
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.components.QrScannerView
import com.plop.app.ui.theme.PondColors
import kotlinx.coroutines.launch

/**
 * 4-step first-time setup and sign-in flow:
 * 1. Welcome -> 2. Find your server (QR or type + confirm) -> 3. Certificate (only if untrusted) -> 4. Sign in.
 * Intermediate progress persists in SessionStore so closing the app mid-setup resumes cleanly.
 */
@Composable
fun LoginScreen(
    repository: PlopRepository,
    account: AccountState,
    onSignedIn: () -> Unit = {},
) {
    val initialStep = remember(account.setupStep, account.address, account.pendingAddress) {
        when {
            account.setupStep == "certificate" && account.pendingAddress.isNotBlank() -> "certificate"
            account.setupStep == "find_server" -> "find_server"
            account.setupStep == "sign_in" && account.address.isNotBlank() -> "sign_in"
            account.address.isNotBlank() -> "sign_in"
            else -> "welcome"
        }
    }
    var step by remember(initialStep) { mutableStateOf(initialStep) }
    var certAddress by remember(account.pendingAddress) { mutableStateOf(account.pendingAddress) }
    var signInAddress by remember(account.address) { mutableStateOf(account.address) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_plop_logo),
            contentDescription = "Plop logo",
            modifier = Modifier.size(76.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text("Plop", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(20.dp))

        when (step) {
            "welcome" -> WelcomeStep(
                onReady = {
                    repository.updateSetupProgress("find_server", "")
                    step = "find_server"
                },
            )
            "find_server" -> FindServerStep(
                repository = repository,
                initialTyped = certAddress.ifBlank { signInAddress },
                onBack = if (signInAddress.isNotBlank()) {
                    {
                        repository.updateSetupProgress("sign_in", "")
                        step = "sign_in"
                    }
                } else null,
                onUntrustedCertificate = { origin ->
                    certAddress = origin
                    repository.updateSetupProgress("certificate", origin)
                    step = "certificate"
                },
                onVerified = { origin ->
                    repository.commitVerifiedAddress(origin)
                    signInAddress = origin
                    certAddress = ""
                    step = "sign_in"
                },
            )
            "certificate" -> CertificateStep(
                repository = repository,
                address = certAddress,
                onChangeAddress = {
                    repository.updateSetupProgress("find_server", certAddress)
                    step = "find_server"
                },
                onVerified = { origin ->
                    repository.commitVerifiedAddress(origin)
                    signInAddress = origin
                    certAddress = ""
                    step = "sign_in"
                },
            )
            else -> SignInStep(
                repository = repository,
                address = signInAddress,
                onChangeAddress = {
                    repository.updateSetupProgress("find_server", signInAddress)
                    step = "find_server"
                },
                onSignedIn = onSignedIn,
            )
        }
    }
}

/** Full-screen address changer launched from Settings while keeping local cache and outbox intact. */
@Composable
fun ChangeServerAddressScreen(
    repository: PlopRepository,
    currentAddress: String,
    onDone: () -> Unit,
    onCancel: () -> Unit,
) {
    var certAddress by remember { mutableStateOf("") }
    var showCert by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Change server address", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(6.dp))
        Text(
            "Your records and unsent changes stay on this phone. You will sign in again on the new address.",
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        if (showCert) {
            CertificateStep(
                repository = repository,
                address = certAddress,
                onChangeAddress = { showCert = false },
                onVerified = { origin ->
                    repository.commitVerifiedAddress(origin)
                    onDone()
                },
            )
        } else {
            FindServerStep(
                repository = repository,
                initialTyped = currentAddress,
                onBack = {
                    repository.updateSetupProgress("", "")
                    onCancel()
                },
                onUntrustedCertificate = { origin ->
                    certAddress = origin
                    repository.updateSetupProgress("certificate", origin)
                    showCert = true
                },
                onVerified = { origin ->
                    repository.commitVerifiedAddress(origin)
                    onDone()
                },
            )
        }
    }
}

@Composable
private fun WelcomeStep(
    onReady: () -> Unit,
) {
    val context = LocalContext.current
    PondCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                OnboardingCopy.ONE_SENTENCE_DESCRIPTION,
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
            Text(
                OnboardingCopy.WELCOME_SUBTITLE,
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Button(
                onClick = onReady,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) {
                Text("My server is ready")
            }
            OutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OnboardingCopy.GET_STARTED_URL)))
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Show me how")
            }
        }
    }
}

@Composable
private fun FindServerStep(
    repository: PlopRepository,
    initialTyped: String,
    onBack: (() -> Unit)?,
    onUntrustedCertificate: (String) -> Unit,
    onVerified: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var scanning by remember { mutableStateOf(false) }
    var showTypeField by remember { mutableStateOf(false) }
    var typedAddress by remember(initialTyped) { mutableStateOf(initialTyped) }
    var candidateOrigin by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            errorMsg = null
            showTypeField = false
            scanning = true
        } else {
            scanning = false
            showTypeField = true
            errorMsg = "Camera permission was denied. Type your server address instead."
        }
    }

    fun startScan() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            errorMsg = null
            showTypeField = false
            scanning = true
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    fun handleQrPayload(raw: String) {
        scanning = false
        when (val result = ServerAddressParser.parseScannedQr(raw)) {
            ScanResult.WireGuardCode -> {
                candidateOrigin = null
                errorMsg = OnboardingCopy.ERR_WIREGUARD_CODE
            }
            ScanResult.NotAnAddress -> {
                candidateOrigin = null
                errorMsg = OnboardingCopy.ERR_NOT_AN_ADDRESS
            }
            is ScanResult.Valid -> {
                errorMsg = null
                candidateOrigin = result.origin
            }
        }
    }

    PondCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Find your server", style = MaterialTheme.typography.titleMedium)
            Text(OnboardingCopy.FIND_SERVER_HINT, style = MaterialTheme.typography.bodySmall)

            if (!errorMsg.isNullOrBlank()) {
                InfoBanner(text = errorMsg!!, isError = true)
            }

            if (candidateOrigin != null) {
                val target = candidateOrigin!!
                PondCard(
                    containerColor = PondColors.Well,
                    contentPadding = 12.dp,
                    cornerRadius = 14.dp,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Connect to $target?",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    busy = true
                                    errorMsg = null
                                    scope.launch {
                                        val res = repository.probeServer(target)
                                        busy = false
                                        when (res) {
                                            is ServerProbeResult.Ok -> onVerified(res.origin)
                                            is ServerProbeResult.UntrustedCertificate ->
                                                onUntrustedCertificate(res.origin)
                                            ServerProbeResult.WrongApp -> {
                                                candidateOrigin = null
                                                errorMsg = OnboardingCopy.ERR_ANOTHER_APP
                                            }
                                            is ServerProbeResult.Failed -> {
                                                candidateOrigin = null
                                                errorMsg = res.message
                                            }
                                        }
                                    }
                                },
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (busy) "Checking…" else "Connect")
                            }
                            OutlinedButton(
                                onClick = { candidateOrigin = null },
                                enabled = !busy,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            } else if (scanning) {
                QrScannerView(
                    onDecoded = ::handleQrPayload,
                    onCameraError = { msg ->
                        scanning = false
                        showTypeField = true
                        errorMsg = msg
                    },
                )
                OutlinedButton(
                    onClick = { scanning = false },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Stop camera")
                }
            } else {
                Button(
                    onClick = ::startScan,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                ) {
                    Icon(
                        Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text("Scan the code", modifier = Modifier.padding(start = 8.dp))
                }
            }

            TextButton(
                onClick = {
                    scanning = false
                    showTypeField = !showTypeField
                    errorMsg = null
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(if (showTypeField) "Hide address field" else "Type the address instead")
            }

            if (showTypeField && candidateOrigin == null) {
                OutlinedTextField(
                    value = typedAddress,
                    onValueChange = { typedAddress = it },
                    label = { Text("Server address") },
                    placeholder = {
                        Text(
                            if (BuildConfig.DEBUG) "https://plop.local or http://10.0.2.2:8080"
                            else "https://plop.local",
                        )
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )
                Button(
                    onClick = {
                        if (typedAddress.trimStart().startsWith("[Interface]")) {
                            errorMsg = OnboardingCopy.ERR_WIREGUARD_CODE
                            return@Button
                        }
                        val parsed = PlopHttp.parseAddress(typedAddress, BuildConfig.DEBUG)
                        if (parsed == null) {
                            errorMsg = OnboardingCopy.ERR_NOT_AN_ADDRESS
                            return@Button
                        }
                        errorMsg = null
                        candidateOrigin = ServerAddressParser.originOf(parsed)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Teal),
                ) {
                    Text("Continue")
                }
            }

            if (onBack != null) {
                TextButton(
                    onClick = onBack,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Back")
                }
            }
        }
    }
}

@Composable
private fun CertificateStep(
    repository: PlopRepository,
    address: String,
    onChangeAddress: () -> Unit,
    onVerified: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }

    PondCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Trust your server’s certificate", style = MaterialTheme.typography.titleMedium)
            InfoBanner(text = OnboardingCopy.ERR_UNTRUSTED_CERT, isError = true)
            if (address.isNotBlank()) {
                Text("Saved address: $address", style = MaterialTheme.typography.bodySmall)
            }
            Text(
                "1. Download your server’s .crt file from StartOS (System → About this Server) or http://your-server-name.local.\n" +
                    "2. Open Android security settings and choose Install a certificate → CA certificate.\n" +
                    "3. Come back here and tap Try again.",
                style = MaterialTheme.typography.bodySmall,
            )

            if (!statusMsg.isNullOrBlank()) {
                InfoBanner(text = statusMsg!!, isError = true)
            }

            Button(
                onClick = {
                    busy = true
                    statusMsg = null
                    scope.launch {
                        val res = repository.probeServer(address)
                        busy = false
                        when (res) {
                            is ServerProbeResult.Ok -> onVerified(res.origin)
                            is ServerProbeResult.UntrustedCertificate ->
                                statusMsg = OnboardingCopy.ERR_UNTRUSTED_CERT
                            ServerProbeResult.WrongApp ->
                                statusMsg = OnboardingCopy.ERR_ANOTHER_APP
                            is ServerProbeResult.Failed ->
                                statusMsg = res.message
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) {
                Text(if (busy) "Checking…" else "Try again")
            }

            OutlinedButton(
                onClick = {
                    val intent = Intent(Settings.ACTION_SECURITY_SETTINGS)
                    runCatching { context.startActivity(intent) }
                        .onFailure {
                            runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) }
                        }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
            ) {
                Text("Open security settings")
            }

            TextButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OnboardingCopy.ROOT_CA_GUIDE_URL)))
                    }
                },
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("Open phone certificate guide")
            }

            TextButton(
                onClick = onChangeAddress,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text("Change address")
            }
        }
    }
}

@Composable
private fun SignInStep(
    repository: PlopRepository,
    address: String,
    onChangeAddress: () -> Unit,
    onSignedIn: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val autofillManager = LocalAutofillManager.current

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var showCantSignIn by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf<SignInOutcome.ConfirmDiscardUnsent?>(null) }

    PondCard {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Sign in", style = MaterialTheme.typography.titleMedium)
                    Text(address, style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onChangeAddress) {
                    Text("Change address")
                }
            }

            Text(OnboardingCopy.SIGN_IN_HINT, style = MaterialTheme.typography.bodySmall)

            if (!errorMsg.isNullOrBlank()) {
                InfoBanner(text = errorMsg!!, isError = true)
            }

            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Username") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.Username },
                shape = RoundedCornerShape(14.dp),
            )

            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentType = ContentType.Password },
                shape = RoundedCornerShape(14.dp),
            )

            Button(
                onClick = {
                    if (username.isBlank() || password.isBlank()) {
                        errorMsg = "Enter your username and password."
                        return@Button
                    }
                    busy = true
                    errorMsg = null
                    scope.launch {
                        when (val outcome = repository.signIn(address, username.trim(), password)) {
                            SignInOutcome.Success -> {
                                autofillManager?.commit()
                                busy = false
                                onSignedIn()
                            }
                            is SignInOutcome.ConfirmDiscardUnsent -> {
                                busy = false
                                confirmDiscard = outcome
                            }
                            is SignInOutcome.Error -> {
                                busy = false
                                errorMsg = outcome.message
                            }
                        }
                    }
                },
                enabled = !busy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
            ) {
                Text(if (busy) "Signing in…" else "Sign in")
            }

            HorizontalDivider(color = PondColors.Border)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showCantSignIn = !showCantSignIn }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Can’t sign in?",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                )
                Icon(
                    if (showCantSignIn) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = PondColors.Muted,
                )
            }
            if (showCantSignIn) {
                Text(
                    OnboardingCopy.CANT_SIGN_IN_MESSAGE,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }

    if (confirmDiscard != null) {
        val pending = confirmDiscard!!
        AlertDialog(
            onDismissRequest = {
                confirmDiscard = null
                scope.launch { repository.cancelPendingSignIn(pending.pendingAuth) }
            },
            title = { Text("Discard unsent changes?") },
            text = {
                Text(
                    "You have ${pending.pendingCount} unsent item(s) queued for ${pending.previousUsername}. " +
                        "Signing in as ${pending.newUsername} will discard them.",
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        confirmDiscard = null
                        busy = true
                        scope.launch {
                            repository.confirmDiscardAndSignIn(pending.pendingAuth)
                            autofillManager?.commit()
                            busy = false
                            onSignedIn()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Rose),
                ) {
                    Text("Discard and sign in")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        confirmDiscard = null
                        scope.launch { repository.cancelPendingSignIn(pending.pendingAuth) }
                    },
                ) {
                    Text("Cancel")
                }
            },
        )
    }
}
