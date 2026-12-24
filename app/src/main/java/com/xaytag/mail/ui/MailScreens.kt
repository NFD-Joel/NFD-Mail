package com.xaytag.mail.ui

import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.view.ContextThemeWrapper
import android.net.Uri
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xaytag.mail.R
import com.xaytag.mail.core.Box as MailBox
import com.xaytag.mail.core.Contact
import com.xaytag.mail.core.LinkInfo
import com.xaytag.mail.core.Unsubscribe
import com.xaytag.mail.core.complete
import com.xaytag.mail.core.unsubscribeOf
import com.xaytag.mail.core.suggest
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.inspectLink
import com.xaytag.mail.core.formatSize
import com.xaytag.mail.core.htmlToText
import com.xaytag.mail.core.shortDate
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
    val dark = LocalDark.current
    var link by remember(mail.key) { mutableStateOf<LinkInfo?>(null) }
    link?.takeIf { !state.locked }?.let { LinkDialog(it) { link = null } }
    var original by remember(mail.key) { mutableStateOf(false) }
    var leaving by remember(mail.key) { mutableStateOf(false) }
    var webFailed by remember(mail.key) { mutableStateOf(false) }
    val body = state.body
    var saving by rememberSaveable(mail.key) { mutableIntStateOf(-1) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val attachment = state.body?.attachments?.getOrNull(saving)
        if (uri != null && attachment != null) viewModel.saveAttachment(mail, attachment, uri)
    }
    Scaffold(
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    val ready = body != null && !state.busy
                    if (mail.box == MailBox.DRAFTS) {
                        TextButton({ body?.let { viewModel.continueWriting(mail, it) } }, enabled = ready) { Text("Continue writing") }
                    } else {
                        TextButton({ body?.let { viewModel.reply(mail, it, all = false) } }, enabled = ready) { Text("Reply") }
                        TextButton({ body?.let { viewModel.reply(mail, it, all = true) } }, enabled = ready) { Text("Reply all") }
                        TextButton({ body?.let { viewModel.forward(mail, it) } }, enabled = ready) { Text("Forward") }
                    }
                }
            }
        },
        topBar = {
            TopAppBar(
                title = {},
                navigationIcon = { BackButton { viewModel.back() } },
                actions = {
                    IconButton(onClick = { viewModel.markUnread(mail) }) {
                        Icon(Icons.Filled.Email, contentDescription = "Mark as unread")
                    }
                    val inTrash = mail.box == MailBox.TRASH
                    IconButton(onClick = {
                        if (inTrash) viewModel.askErase(listOf(mail)) else viewModel.move(listOf(mail), MailBox.TRASH)
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = if (inTrash) "Delete forever" else "Move to Trash")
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
                                        viewModel.move(listOf(mail), target)
                                    })
                                }
                            if (state.topics.on && mail.box == MailBox.INBOX) {
                                DropdownMenuItem(text = { Text("Change category") }, onClick = {
                                    moveMenu = false
                                    viewModel.askAssign(listOf(mail))
                                })
                            }
                            if (dark && body?.html != null) {
                                DropdownMenuItem(
                                    text = { Text(if (original) "Darken this mail" else "Show original colors") },
                                    onClick = {
                                        moveMenu = false
                                        original = !original
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            val conversation = remember(state.lists, state.found, state.kept, mail.key) { state.conversation(mail) }
            if (conversation.size > 1) ConversationBar(mail, conversation, state, viewModel)
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(mail.subject.ifBlank { "(No subject)" }, style = MaterialTheme.typography.titleLarge)
                Text("${mail.fromName} <${mail.fromAddress}>".trim(), style = MaterialTheme.typography.bodyMedium)
                Text(
                    "To ${body?.to.orEmpty()}\n" + Instant.ofEpochMilli(mail.dateMillis).atZone(ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!body?.cc.isNullOrBlank()) {
                    Text(
                        "Cc ${body?.cc}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (body != null && body.attachments.isNotEmpty()) {
                    Column(Modifier.padding(top = 8.dp).heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                        body.attachments.forEach { attachment ->
                            FileRow(attachment.name, attachment.size, { viewModel.openAttachment(mail, attachment, body.attachments) }) {
                                TextButton(
                                    enabled = !state.busy,
                                    onClick = {
                                        saving = attachment.index
                                        saveAs.launch(attachment.name)
                                    },
                                ) { Text("Save") }
                            }
                        }
                    }
                }
                // Nicht im Spam: eine Abmeldung verrät dort nur, dass die Adresse gelesen wird.
                val leave = if (mail.box == MailBox.SPAM || mail.box == MailBox.SENT) null else unsubscribeOf(mail.listInfo)
                Row {
                    if (body?.html != null && !images && !webFailed) {
                        TextButton(onClick = { images = true }) { Text("Load remote images") }
                    }
                    if (leave != null) {
                        TextButton(onClick = { leaving = true }, enabled = !state.busy) { Text("Unsubscribe") }
                    }
                }
                if (leaving && leave != null && !state.locked) {
                    UnsubscribeDialog(mail, leave, state, { leaving = false }) {
                        leaving = false
                        if (leave.oneClick || leave.mail != null) viewModel.unsubscribe(mail)
                        else link = leave.web?.let { inspectLink(it, null) }
                    }
                }
            }
            HorizontalDivider()
            when {
                body == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                body.html != null && !webFailed -> HtmlView(body.html, images, dark && !original, Modifier.fillMaxSize(), onLink = { url ->
                    if (url.startsWith("mailto:", ignoreCase = true)) {
                        viewModel.composeTo(Uri.decode(url.substringAfter(':').substringBefore('?')))
                    } else link = inspectLink(url, body.html)
                }) { webFailed = true }
                else -> SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    Text(body.text ?: body.html?.let(::htmlToText) ?: "(No text)", Modifier.padding(16.dp))
                }
            }
        }
    }
}

/** Zeigt vor dem Öffnen, wohin ein Link wirklich führt. */
@Composable
private fun LinkDialog(link: LinkInfo, onDone: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Open this link?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(link.site.ifEmpty { link.host }, style = MaterialTheme.typography.titleLarge)
                link.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                SelectionContainer {
                    Text(
                        if (link.url.length > 600) link.url.take(600) + "…" else link.url,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link.url))) }
                onDone()
            }) { Text("Open") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(link.url))
                    onDone()
                }) { Text("Copy") }
                TextButton(onClick = onDone) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun UnsubscribeDialog(mail: MailHeader, way: Unsubscribe, state: UiState, onCancel: () -> Unit, onConfirm: () -> Unit) {
    val web = way.web?.let { inspectLink(it, null).site }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Unsubscribe from ${mail.person}?") },
        text = {
            Text(
                when {
                    way.oneClick -> "The app tells $web to stop sending you this newsletter."
                    way.mail != null -> "The app sends a mail from ${state.accounts.firstOrNull { it.id == mail.accountId }?.email} to " +
                        way.mail.substringAfter(':').substringBefore('?') + "."
                    else -> "This sender only offers a page in the browser."
                } + " Only do this for senders you know. Move unknown ones to Spam instead.",
            )
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(if (way.oneClick || way.mail != null) "Unsubscribe" else "Show link") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
fun EraseDialog(erase: Erase, viewModel: MailViewModel) {
    val what = if (erase.count == 1) "1 mail" else "${erase.count} mails"
    AlertDialog(
        onDismissRequest = { viewModel.cancelErase() },
        title = { Text(if (erase.folders.isEmpty()) "Delete forever?" else "Empty ${erase.box.label}?") },
        text = {
            val names = viewModel.state.value.accounts.filter { it.id in erase.folders }.joinToString(", ") { it.email }
            Text("$what will be deleted from the server" + (if (names.isEmpty()) "" else " ($names)") + ". This cannot be undone.")
        },
        confirmButton = {
            TextButton(onClick = { viewModel.confirmErase() }) { Text("Delete $what", color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { viewModel.cancelErase() }) { Text("Cancel") } },
    )
}

/** Blättert durch die Mails einer Unterhaltung. Antippen zeigt alle auf einen Blick. */
@Composable
private fun ConversationBar(mail: MailHeader, all: List<MailHeader>, state: UiState, viewModel: MailViewModel) {
    var open by rememberSaveable { mutableStateOf(false) }
    val position = all.indexOfFirst { it.key == mail.key }
        .let { i -> if (i >= 0) i else all.indexOfFirst { it.messageId == mail.messageId } }.coerceAtLeast(0)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Mail ${position + 1} of ${all.size}",
                    Modifier.weight(1f).clickable(onClickLabel = if (open) "Hide list" else "Show all") { open = !open }
                        .padding(vertical = 12.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
                TextButton({ viewModel.open(all[position - 1]) }, enabled = position > 0) { Text("Older") }
                TextButton({ viewModel.open(all[position + 1]) }, enabled = position < all.lastIndex) { Text("Newer") }
            }
            if (open) {
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    all.forEachIndexed { i, item ->
                        val weight = if (item.read) FontWeight.Normal else FontWeight.SemiBold
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                open = false
                                if (i != position) viewModel.open(item)
                            }
                                .background(if (i == position) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                if (item.box == MailBox.SENT) "Me" else item.fromName.ifBlank { item.fromAddress },
                                Modifier.widthIn(max = 120.dp), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                state.previews[item.key]?.text.orEmpty(), Modifier.weight(1f), maxLines = 1,
                                overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = muted,
                            )
                            Text(shortDate(item.dateMillis), style = MaterialTheme.typography.labelMedium, color = muted)
                        }
                    }
                }
            }
        }
    }
}

/** Adressfeld mit Vorschlägen. Merkt sich die Schreibmarke selbst, damit sie nach einem Vorschlag am Ende steht. */
@Composable
private fun RecipientField(
    label: String, value: String, contacts: List<Contact>, options: KeyboardOptions, onChange: (String) -> Unit,
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var focused by remember { mutableStateOf(false) }
    OutlinedTextField(
        field,
        {
            field = it
            if (it.text != value) onChange(it.text)
        },
        Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
        label = { Text(label) }, keyboardOptions = options,
    )
    if (!focused) return
    suggest(field.text, contacts).forEach { contact ->
        Column(
            Modifier.fillMaxWidth().clickable {
                val text = complete(field.text, contact)
                field = TextFieldValue(text, TextRange(text.length))
                onChange(text)
            }.padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (contact.name.isNotBlank()) Text(contact.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                contact.address, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FileRow(name: String, size: Long, onClick: (() -> Unit)?, action: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(enabled = onClick != null) { onClick?.invoke() }.padding(vertical = 8.dp)) {
            Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Text(
                formatSize(size), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        action()
    }
}

/** Zeigt HTML ohne JavaScript und ohne Dateizugriff. Externe Inhalte sind gesperrt, bis man sie freigibt. */
@Composable
private fun HtmlView(html: String, loadImages: Boolean, dark: Boolean, modifier: Modifier, onLink: (String) -> Unit, onFailed: () -> Unit) {
    val follow by rememberUpdatedState(onLink)
    val background = if (dark) MaterialTheme.colorScheme.background.toArgb() else android.graphics.Color.WHITE
    // Der WebView richtet sich nach dem Thema, mit dem er erzeugt wurde. Beim Umschalten also neu erzeugen.
    key(dark) { AndroidView(
        modifier = modifier,
        factory = { context ->
            val night = Configuration(context.resources.configuration).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            }
            val themed = ContextThemeWrapper(context, R.style.Theme_NfdMail).apply { applyOverrideConfiguration(night) }
            WebView(themed).apply {
                if (Build.VERSION.SDK_INT >= 33) settings.isAlgorithmicDarkeningAllowed = dark
                setBackgroundColor(background)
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
                        // Nur nach Antippen, und nie ohne Rückfrage.
                        if (request.hasGesture() && request.url.scheme?.lowercase() in setOf("http", "https", "mailto")) {
                            follow(request.url.toString())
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
    ) }
}

private const val VIEWPORT = "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposeScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    val draft = state.draft ?: return
    var senderMenu by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { viewModel.attach(it) }
    if (state.askSaveDraft) {
        AlertDialog(
            onDismissRequest = { viewModel.keepWriting() },
            title = { Text("Save this mail as a draft?") },
            text = { Text("You will find it in Drafts and can finish it later.") },
            confirmButton = { TextButton(onClick = { viewModel.saveDraft() }) { Text("Save draft") } },
            dismissButton = { TextButton(onClick = { viewModel.discardDraft() }) { Text("Discard") } },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("New mail") },
                navigationIcon = { BackButton { viewModel.back() } },
                actions = {
                    IconButton(onClick = { pick.launch(arrayOf("*/*")) }, enabled = !state.busy) {
                        Icon(Icons.Filled.Add, contentDescription = "Attach files")
                    }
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
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box {
                TextButton(onClick = { senderMenu = true }) {
                    Text("From: " + state.accounts.firstOrNull { it.id == draft.accountId }?.email.orEmpty())
                }
                DropdownMenu(expanded = senderMenu, onDismissRequest = { senderMenu = false }) {
                    state.accounts.forEach { account ->
                        DropdownMenuItem(text = { Text(account.email) }, onClick = {
                            viewModel.edit { it.copy(accountId = account.id) }
                            senderMenu = false
                        })
                    }
                }
            }
            val email = KeyboardOptions(keyboardType = KeyboardType.Email)
            val contacts = remember(draft.id) { viewModel.contacts() }
            key(draft.id) {
                RecipientField("To (separate with commas)", draft.to, contacts, email) { v -> viewModel.edit { it.copy(to = v) } }
                RecipientField("Cc", draft.cc, contacts, email) { v -> viewModel.edit { it.copy(cc = v) } }
                RecipientField("Bcc", draft.bcc, contacts, email) { v -> viewModel.edit { it.copy(bcc = v) } }
            }
            OutlinedTextField(
                draft.subject, { v -> viewModel.edit { it.copy(subject = v) } }, Modifier.fillMaxWidth(),
                label = { Text("Subject") }, singleLine = true,
            )
            draft.files.forEach { file ->
                FileRow(file.name, file.size, null) {
                    IconButton(onClick = { viewModel.detach(file) }, enabled = !state.busy) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove attachment")
                    }
                }
            }
            OutlinedTextField(
                draft.text, { v -> viewModel.edit { it.copy(text = v) } },
                Modifier.fillMaxWidth().padding(vertical = 8.dp).heightIn(min = 240.dp), label = { Text("Message") },
            )
            val signature = state.signatures[draft.accountId].orEmpty()
            if (signature.isNotEmpty()) {
                Row(Modifier.padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (draft.sign) "Signature, added when sending" else "No signature",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (draft.sign) Text(signature, style = MaterialTheme.typography.bodyMedium)
                    }
                    TextButton(onClick = { viewModel.edit { it.copy(sign = !it.sign) } }) { Text(if (draft.sign) "Remove" else "Add") }
                }
            }
        }
    }
}
