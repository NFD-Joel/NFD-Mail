package com.xaytag.mail.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xaytag.mail.core.Category

class MainActivity : ComponentActivity() {
    private val viewModel: MailViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onStart() {
        super.onStart()
        viewModel.wake()
    }

    override fun onStop() {
        viewModel.asleep()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val context = LocalContext.current
            val colors = when {
                Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = colors) {
                val state by viewModel.state.collectAsState()
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(state.notice) {
                    state.notice?.let { notice ->
                        val result = snackbar.showSnackbar(
                            notice.text,
                            actionLabel = notice.undo?.let { "Undo" },
                            withDismissAction = notice.undo == null,
                            duration = if (notice.text.length > 60) SnackbarDuration.Long else SnackbarDuration.Short,
                        )
                        viewModel.noticeShown()
                        if (result == SnackbarResult.ActionPerformed) notice.undo?.let(viewModel::undo)
                    }
                }
                LaunchedEffect(state.uploads.isNotEmpty()) {
                    // Erst beim ersten Senden fragen, wenn klar ist, wofür.
                    if (state.uploads.isNotEmpty() && Build.VERSION.SDK_INT >= 33 && viewModel.shouldAskForNotifications()) {
                        askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                val atRoot = (state.screen == Screen.Inbox && state.category == Category.INBOX) ||
                    (state.screen == Screen.AddAccount && state.accounts.isEmpty())
                BackHandler(enabled = !atRoot) { viewModel.back() }

                when (val screen = state.screen) {
                    Screen.Inbox -> InboxScreen(state, viewModel, snackbar)
                    Screen.Accounts -> SettingsScreen(state, viewModel, snackbar)
                    Screen.AddAccount -> AddAccountScreen(state, viewModel, snackbar)
                    is Screen.Read -> ReadScreen(screen.mail, state, viewModel, snackbar)
                    is Screen.Images -> ImageScreen(screen, viewModel, snackbar)
                    is Screen.Compose -> ComposeScreen(state, viewModel, snackbar)
                }
            }
        }
    }
}
