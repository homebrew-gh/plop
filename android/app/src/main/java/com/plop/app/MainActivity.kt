package com.plop.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Label
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.plop.app.ui.components.WorkerPresenceChip
import com.plop.app.ui.screens.ChangeServerAddressScreen
import com.plop.app.ui.screens.DropsScreen
import com.plop.app.ui.screens.FileViewerScreen
import com.plop.app.ui.screens.FileViewerTarget
import com.plop.app.ui.screens.LoginScreen
import com.plop.app.ui.screens.QueueScreen
import com.plop.app.ui.screens.SafetyScreen
import com.plop.app.ui.screens.TagsScreen
import com.plop.app.ui.theme.PondColors
import com.plop.app.ui.theme.PondCourierTheme

private enum class PlopTab(val label: String, val icon: ImageVector) {
    Queue("Queue", Icons.Rounded.Inbox),
    Drops("From Agents", Icons.Rounded.Inventory2),
    Tags("Tags", Icons.AutoMirrored.Rounded.Label),
    Safety("Safety", Icons.Rounded.Shield),
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as PlopApp).container

        setContent {
            PondCourierTheme {
                PlopRoot(container)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlopRoot(container: PlopContainer) {
    val repo = container.repository
    val transcriber = container.voiceTranscriber
    val account by repo.account.collectAsState()
    val jobs by repo.jobs.collectAsState()
    val drops by repo.drops.collectAsState()
    val policies by repo.policies.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner, account.signedIn) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (account.signedIn) repo.startForegroundPolling()
                Lifecycle.Event.ON_STOP -> repo.stopPolling()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (account.signedIn && lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            repo.startForegroundPolling()
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            repo.stopPolling()
        }
    }

    if (!account.signedIn) {
        LoginScreen(
            repository = repo,
            account = account,
        )
        return
    }

    var currentTab by remember { mutableStateOf(PlopTab.Queue) }
    var viewingFile by remember { mutableStateOf<FileViewerTarget?>(null) }
    var changingAddress by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }

    val reviewCount = jobs.count { it.status == "needs_review" }
    val newDropsCount = drops.count { it.state == "new" }

    if (changingAddress) {
        BackHandler { changingAddress = false }
        ChangeServerAddressScreen(
            repository = repo,
            currentAddress = account.address,
            onDone = { changingAddress = false },
            onCancel = { changingAddress = false },
        )
        return
    }

    if (viewingFile != null) {
        BackHandler { viewingFile = null }
        FileViewerScreen(
            repository = repo,
            target = viewingFile!!,
            onBack = { viewingFile = null },
        )
        return
    }

    Scaffold(
        containerColor = PondColors.Canvas,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PondColors.Canvas),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_plop_logo),
                            contentDescription = null,
                            modifier = Modifier.size(30.dp),
                        )
                        Text(
                            "Plop",
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                },
                actions = {
                    Box(modifier = Modifier.padding(end = 12.dp)) {
                        WorkerPresenceChip(policies = policies)
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar(containerColor = PondColors.Surface) {
                for (tab in PlopTab.entries) {
                    val badgeCount = when (tab) {
                        PlopTab.Queue -> reviewCount
                        PlopTab.Drops -> newDropsCount
                        else -> 0
                    }
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { currentTab = tab },
                        icon = {
                            if (badgeCount > 0) {
                                BadgedBox(
                                    badge = {
                                        Badge(containerColor = if (tab == PlopTab.Queue) PondColors.Koi else PondColors.Teal) {
                                            Text(badgeCount.toString())
                                        }
                                    },
                                ) {
                                    Icon(tab.icon, contentDescription = tab.label)
                                }
                            } else {
                                Icon(tab.icon, contentDescription = tab.label)
                            }
                        },
                        label = { Text(tab.label, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = PondColors.MatchaDark,
                            selectedTextColor = PondColors.MatchaDark,
                            indicatorColor = PondColors.MatchaSoft,
                            unselectedIconColor = PondColors.Muted,
                            unselectedTextColor = PondColors.Muted,
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding)) {
            when (currentTab) {
                PlopTab.Queue -> QueueScreen(
                    repository = repo,
                    transcriber = transcriber,
                    snackbarHostState = snackbarHostState,
                    onOpenFile = { viewingFile = it },
                )
                PlopTab.Drops -> DropsScreen(
                    repository = repo,
                    snackbarHostState = snackbarHostState,
                    onOpenFile = { viewingFile = it },
                    onConnectAgent = { currentTab = PlopTab.Safety },
                )
                PlopTab.Tags -> TagsScreen(
                    repository = repo,
                    transcriber = transcriber,
                    snackbarHostState = snackbarHostState,
                )
                PlopTab.Safety -> SafetyScreen(
                    repository = repo,
                    transcriber = transcriber,
                    snackbarHostState = snackbarHostState,
                    onChangeAddress = { changingAddress = true },
                )
            }
        }
    }
}
