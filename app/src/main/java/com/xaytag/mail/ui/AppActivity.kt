package com.xaytag.mail.ui

import android.Manifest
import android.content.Intent
import android.net.MailTo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import com.xaytag.mail.AppTheme
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.ThemeMode
import com.xaytag.mail.data.UnreadWidget
import kotlinx.coroutines.withTimeoutOrNull

class AppActivity : ComponentActivity() {
    private val viewModel: MailViewModel by viewModels()
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Besuch aus einer anderen App, die etwas geteilt hat: Danach geht es mit einem Schritt dorthin zurück. */
    private enum class Visit { NONE, WAITING, WRITING, SENT }
    private var visit by mutableStateOf(Visit.NONE)
    private fun leave() {
        visit = Visit.NONE
        moveTaskToBack(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        visit = Visit.NONE
        follow(intent)
    }

    private fun follow(intent: Intent) {
        // Aus der App-Übersicht kommt der alte Auftrag noch einmal.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.action in listOf(Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE, Intent.ACTION_SENDTO, Intent.ACTION_VIEW)) visit = Visit.WAITING
        when (intent.action) {
            UnreadWidget.OPEN_UNREAD -> viewModel.openUnread()
            UnreadWidget.WRITE -> viewModel.composeFromWidget()
            Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> viewModel.composeShared(
                to = intent.getStringArrayExtra(Intent.EXTRA_EMAIL).orEmpty().joinToString(", "),
                subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty(),
                text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty(),
                uris = streams(intent),
            )
            Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> intent.dataString?.let { link ->
                val mail = runCatching { MailTo.parse(link) }.getOrNull() ?: return
                viewModel.composeShared(mail.to.orEmpty(), mail.subject.orEmpty(), mail.body.orEmpty(), emptyList(), mail.cc.orEmpty())
            }
        }
    }

    /** Nur Dateien, die eine andere App freigibt. Eigene Dateien darf niemand von außen anhängen lassen. */
    private fun streams(intent: Intent): List<Uri> {
        val all = if (intent.action == Intent.ACTION_SEND_MULTIPLE) IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        return all.filter { it.scheme == "content" && it.host?.startsWith(packageName) == false && it.userInfo == null }
    }

    /** Nach einem Abbruch nicht sofort wieder fragen, sondern auf den Knopf warten. */
    private var askOnResume = false

    override fun onStart() {
        super.onStart()
        viewModel.wake()
        askOnResume = true
    }

    override fun onResume() {
        super.onResume()
        if (askOnResume && viewModel.state.value.locked) unlock()
        askOnResume = false
    }

    private fun unlock() {
        if (!isPhoneSecure(this)) {
            // Ohne Gerätesperre lässt sich nichts abfragen. Sie zu entfernen verlangt selbst den Code.
            viewModel.unlock()
            viewModel.tell("App lock is off because this phone has no screen lock")
        } else confirmOwner(this, "Unlock NFD Mail") { if (it) viewModel.unlock() }
    }

    override fun onStop() {
        visit = Visit.NONE
        viewModel.asleep()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Nach dem Drehen oder Wiederherstellen nicht erneut springen.
        if (savedInstanceState == null) follow(intent)
        setContent {
            val state by viewModel.state.collectAsState()
            val look = state.look
            val dark = when (look.theme) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(dark) {
                val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
                // Sonst legt Android einen Streifen hinter die drei Knöpfe.
                window.isNavigationBarContrastEnforced = false
                onDispose {}
            }
            // Hier oben gemerkt, damit die Liste nach dem Lesen einer Mail an derselben Stelle steht.
            val memory = remember(state.category, state.selected, state.sort, state.topic) { InboxMemory() }
            LaunchedEffect(state.lockOn) {
                // Blendet den Inhalt in der App-Übersicht aus, Screenshots bleiben möglich.
                if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!state.lockOn)
            }
            val confirm: (String, () -> Unit) -> Unit = { title, onOk ->
                if (!isPhoneSecure(this)) viewModel.tell("Set up a screen lock in the phone settings first")
                else confirmOwner(this, title) { if (it) onOk() }
            }
            CompositionLocalProvider(LocalDark provides dark, LocalColored provides look.accents, LocalConfirmOwner provides confirm) { AppTheme(dark, look.black) {
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(state.notice) {
                    state.notice?.let { notice ->
                        val recall = notice.recall
                        if (recall != null) {
                            // Verschwindet genau dann, wenn die Bedenkzeit abläuft.
                            val result = withTimeoutOrNull(notice.recallMs) {
                                snackbar.showSnackbar(notice.text, actionLabel = "Undo", duration = SnackbarDuration.Indefinite)
                            }
                            viewModel.noticeShown()
                            if (result == SnackbarResult.ActionPerformed) viewModel.recall(recall)
                            return@let
                        }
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
                val atRoot = (state.screen == Screen.Inbox && state.category == Category.INBOX && state.picked.isEmpty() && state.query.isEmpty() && state.topic == null) ||
                    (state.screen == Screen.AddAccount && state.accounts.isEmpty())
                BackHandler(enabled = !atRoot) { viewModel.back() }
                val writing = state.screen is Screen.Compose || state.screen is Screen.Images
                LaunchedEffect(writing, visit) {
                    if (visit == Visit.WAITING && writing) visit = Visit.WRITING
                    // Nach dem Abschicken bleibt die App offen, damit "Undo" erreichbar ist. Ein Schritt zurück genügt dann.
                    else if (visit == Visit.WRITING && !writing) if (viewModel.sent) visit = Visit.SENT else leave()
                }
                BackHandler(enabled = visit == Visit.SENT && !writing) { leave() }

                when (val screen = state.screen) {
                    Screen.Inbox -> InboxScreen(state, viewModel, snackbar, memory)
                    Screen.Accounts -> SettingsScreen(state, viewModel, snackbar)
                    Screen.Topics -> TopicsScreen(state, viewModel, snackbar)
                    Screen.AddAccount -> AddAccountScreen(state, viewModel, snackbar)
                    is Screen.Read -> ReadScreen(screen.mail, state, viewModel, snackbar)
                    is Screen.Images -> ImageScreen(screen, viewModel, snackbar)
                    is Screen.Compose -> ComposeScreen(state, viewModel, snackbar)
                }
                state.erase?.takeIf { !state.locked }?.let { EraseDialog(it, viewModel) }
                if (state.assign.isNotEmpty() && !state.locked) AssignDialog(state.assign, state, viewModel)
                if (state.locked) {
                    LockScreen { unlock() }
                    BackHandler { moveTaskToBack(true) }
                }
            } }
        }
    }
}
