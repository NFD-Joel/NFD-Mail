package com.xaytag.mail.ui

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

class MainActivity : ComponentActivity() {
    private val viewModel: MailViewModel by viewModels()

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
                LaunchedEffect(state.message) {
                    state.message?.let {
                        snackbar.showSnackbar(it, withDismissAction = true)
                        viewModel.messageShown()
                    }
                }
                val atRoot = state.screen == Screen.Inbox ||
                    (state.screen == Screen.AddAccount && state.accounts.isEmpty())
                BackHandler(enabled = !atRoot) { viewModel.back() }

                when (val screen = state.screen) {
                    Screen.Inbox -> InboxScreen(state, viewModel, snackbar)
                    Screen.Accounts -> AccountsScreen(state, viewModel, snackbar)
                    Screen.AddAccount -> AddAccountScreen(state, viewModel, snackbar)
                    is Screen.Read -> ReadScreen(screen.mail, state, viewModel, snackbar)
                    is Screen.Compose -> ComposeScreen(state, viewModel, snackbar)
                }
            }
        }
    }
}
