package com.plop.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.plop.app.BuildConfig
import com.plop.app.R
import com.plop.app.data.repo.PlopRepository
import com.plop.app.ui.components.InfoBanner
import com.plop.app.ui.components.PondCard
import com.plop.app.ui.theme.PondColors
import kotlinx.coroutines.launch

@Composable
fun LoginScreen(
    repository: PlopRepository,
    initialAddress: String,
    onSignedIn: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var address by remember(initialAddress) { mutableStateOf(initialAddress) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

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
            modifier = Modifier.size(84.dp),
        )
        Spacer(Modifier.height(10.dp))
        Text("Plop", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Self-hosted airlock between you & your AI agents",
            style = MaterialTheme.typography.bodySmall,
        )
        Spacer(Modifier.height(24.dp))

        PondCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Connect to your server", style = MaterialTheme.typography.titleMedium)

                if (!errorMsg.isNullOrBlank()) {
                    InfoBanner(text = errorMsg!!, isError = true)
                }

                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("Server address") },
                    placeholder = {
                        Text(if (BuildConfig.DEBUG) "https://plop.local or http://10.0.2.2:8080" else "https://plop.local")
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )

                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("Username") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )

                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                )

                Button(
                    onClick = {
                        if (address.isBlank() || username.isBlank() || password.isBlank()) {
                            errorMsg = "Enter server address, username, and password."
                            return@Button
                        }
                        busy = true
                        errorMsg = null
                        scope.launch {
                            val res = repository.signIn(address, username.trim(), password)
                            busy = false
                            res.onSuccess { onSignedIn() }
                                .onFailure { errorMsg = it.message ?: "Sign in failed." }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = PondColors.Matcha),
                ) {
                    Text(if (busy) "Connecting…" else "Sign In")
                }

                Text(
                    text = if (BuildConfig.DEBUG) {
                        "Uses HTTPS on LAN/Start9 (trusts user CA certs). Debug builds also allow local http://10.0.2.2 / 127.0.0.1."
                    } else {
                        "Connects over HTTPS and trusts your installed Start9 root CA."
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
