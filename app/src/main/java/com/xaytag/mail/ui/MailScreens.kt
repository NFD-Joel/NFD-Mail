package com.xaytag.mail.ui

import android.content.Intent
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xaytag.mail.core.Box as MailBox
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.htmlToText
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun BackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadScreen(mail: MailHeader, state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    var images by remember(mail.key) { mutableStateOf(false) }
    var moveMenu by remember(mail.key) { mutableStateOf(false) }
    var webFailed by remember(mail.key) { mutableStateOf(false) }
    val body = state.body
    Scaffold(
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { BackButton { viewModel.back() } },
                actions = {
                    IconButton(onClick = { viewModel.markUnread(mail) }) {
                        Icon(Icons.Filled.Email, contentDescription = "Mark as unread")
                    }
                    if (mail.box != MailBox.TRASH) {
                        IconButton(onClick = { viewModel.move(mail, MailBox.TRASH) }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Move to Trash")
                        }
                    }
                    IconButton(onClick = { body?.let { viewModel.reply(mail, it) } }, enabled = body != null) {
                        Icon(Icons.Filled.Edit, contentDescription = "Reply")
                    }
                    Box {
                        IconButton(onClick = { moveMenu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Move to")
                        }
                        DropdownMenu(expanded = moveMenu, onDismissRequest = { moveMenu = false }) {
                            listOf(MailBox.INBOX, MailBox.ARCHIVE, MailBox.SPAM, MailBox.TRASH)
                                .filter { it != mail.box }
                                .forEach { target ->
                                    DropdownMenuItem(text = { Text("Move to ${target.label}") }, onClick = {
                                        moveMenu = false
                                        viewModel.move(mail, target)
                                    })
                                }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(mail.subject.ifBlank { "(No subject)" }, style = MaterialTheme.typography.titleLarge)
                Text("${mail.fromName} <${mail.fromAddress}>".trim(), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "To ${body?.to.orEmpty()}\n" + Instant.ofEpochMilli(mail.dateMillis).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!body?.attachments.isNullOrEmpty()) {
                    Text("Attachments: " + body?.attachments?.joinToString(", "), style = MaterialTheme.typography.bodySmall)
                }
                if (body?.html != null && !images && !webFailed) {
                    TextButton(onClick = { images = true }) { Text("Load remote images") }
                }
            }
            HorizontalDivider()
            when {
                body == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                body.html != null && !webFailed -> HtmlView(body.html, images, Modifier.fillMaxSize()) { webFailed = true }
                else -> SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Text(body.text ?: body.html?.let(::htmlToText) ?: "(No text)", Modifier.padding(16.dp))
                }
            }
        }
    }
}

/** Zeigt HTML ohne JavaScript und ohne Dateizugriff. Externe Inhalte sind gesperrt, bis man sie freigibt. */
@Composable
private fun HtmlView(html: String, loadImages: Boolean, modifier: Modifier, onFailed: () -> Unit) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.safeBrowsingEnabled = false
                webViewClient = object : WebViewClient() {
                    // Beendet GrapheneOS den WebView-Prozess (z. B. Speicherschutz), würde sonst die ganze App
                    // abstürzen. Stattdessen zeigen wir die Mail als Text.
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        onFailed()
                        return true
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        // Links nur nach Antippen und nur im Browser öffnen.
                        if (request.hasGesture() && request.url.scheme in setOf("http", "https")) {
                            runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.url.toString()))) }
                        }
                        return true
                    }
                }
            }
        },
        update = { view ->
            val wanted = html to loadImages
            if (view.tag != wanted) {
                view.tag = wanted
                view.settings.blockNetworkLoads = !loadImages
                view.loadDataWithBaseURL(null, VIEWPORT + html, "text/html", "utf-8", null)
            }
        },
        onRelease = { it.destroy() },
    )
}

private const val VIEWPORT = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposeScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    val draft = state.draft ?: return
    var senderMenu by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New mail") },
                navigationIcon = { BackButton { viewModel.back() } },
                actions = {
                    IconButton(onClick = { viewModel.send() }, enabled = !state.busy) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        ) {
            Box {
                TextButton(onClick = { senderMenu = true }) {
                    Text("From: " + state.accounts.firstOrNull { it.id == draft.accountId }?.email.orEmpty())
                }
                DropdownMenu(expanded = senderMenu, onDismissRequest = { senderMenu = false }) {
                    state.accounts.forEach { account ->
                        DropdownMenuItem(text = { Text(account.email) }, onClick = {
                            viewModel.edit(draft.copy(accountId = account.id))
                            senderMenu = false
                        })
                    }
                }
            }
            val email = KeyboardOptions(keyboardType = KeyboardType.Email)
            OutlinedTextField(
                draft.to, { viewModel.edit(draft.copy(to = it)) }, Modifier.fillMaxWidth(),
                label = { Text("To (separate with commas)") }, keyboardOptions = email,
            )
            OutlinedTextField(
                draft.cc, { viewModel.edit(draft.copy(cc = it)) }, Modifier.fillMaxWidth(),
                label = { Text("Cc") }, keyboardOptions = email,
            )
            OutlinedTextField(
                draft.subject, { viewModel.edit(draft.copy(subject = it)) }, Modifier.fillMaxWidth(),
                label = { Text("Subject") }, singleLine = true,
            )
            OutlinedTextField(
                draft.text, { viewModel.edit(draft.copy(text = it)) },
                Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 240.dp), label = { Text("Message") },
            )
        }
    }
}
