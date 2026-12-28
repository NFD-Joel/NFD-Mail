package com.xaytag.mail.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xaytag.mail.R
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Auth
import com.xaytag.mail.core.Provider
import com.xaytag.mail.core.Security
import com.xaytag.mail.core.Server
import com.xaytag.mail.core.SwipeAction
import com.xaytag.mail.core.ThemeMode
import com.xaytag.mail.core.looksWrong
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    var removing by remember { mutableStateOf<Account?>(null) }
    var editing by remember { mutableStateOf<Account?>(null) }
    var signing by remember { mutableStateOf<Account?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = { BackButton { viewModel.back() } },
                actions = {
                    IconButton(onClick = { viewModel.show(Screen.AddAccount) }) {
                        Icon(painterResource(R.drawable.plus), contentDescription = "Add account")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            Heading("Appearance")
            Picker("Theme", state.look.theme.label, ThemeMode.entries.map { it.label }) {
                viewModel.setLook(state.look.copy(theme = ThemeMode.entries[it]))
            }
            ListItem(
                headlineContent = { Text("Pure black") },
                supportingContent = { Text("For dark mode. Saves some battery on OLED screens.") },
                trailingContent = { Switch(state.look.black, { viewModel.setLook(state.look.copy(black = it)) }) },
            )
            ListItem(
                headlineContent = { Text("Color accents") },
                supportingContent = { Text("Small colored squares for senders. Turn off to keep everything grey.") },
                trailingContent = { Switch(state.look.accents, { viewModel.setLook(state.look.copy(accents = it)) }) },
            )
            ListItem(
                headlineContent = { Text("Compact list") },
                supportingContent = { Text("Shows more mails, without preview and attachments.") },
                trailingContent = { Switch(state.look.compact, { viewModel.setLook(state.look.copy(compact = it)) }) },
            )
            ListItem(
                headlineContent = { Text("Group conversations") },
                supportingContent = { Text("Shows a mail and its replies as one entry. Swiping then applies to all of them.") },
                trailingContent = {
                    Switch(state.look.conversations, { viewModel.setLook(state.look.copy(conversations = it)) })
                },
            )
            ListItem(
                modifier = Modifier.clickable { viewModel.show(Screen.Topics) },
                headlineContent = { Text("Categories") },
                supportingContent = {
                    Text(if (state.topics.on) "On, ${state.topics.shown.size} shown" else "Off")
                },
            )
            val icon = rememberAppIcon("com.xaytag.mail.ui.MainActivity", "com.xaytag.mail.Icon")
            var now by remember { mutableStateOf(icon.current) }
            IconPicker("App icon", R.drawable.ic_fg, icon, now) { now = it }
            Heading("Swipe gestures")
            SwipePicker("Swipe right", state.swipeRight) { viewModel.setSwipes(it, state.swipeLeft) }
            SwipePicker("Swipe left", state.swipeLeft) { viewModel.setSwipes(state.swipeRight, it) }
            Heading("Writing")
            val waits = listOf(0, 5, 10, 20)
            fun wait(seconds: Int) = if (seconds == 0) "Off, send right away" else "$seconds seconds"
            Picker("Time to undo sending", wait(state.undoSeconds), waits.map(::wait)) { viewModel.setUndoSeconds(waits[it]) }
            state.accounts.forEach { account ->
                ListItem(
                    modifier = Modifier.clickable { signing = account },
                    headlineContent = { Text(if (state.accounts.size > 1) "Signature for ${account.email}" else "Signature") },
                    supportingContent = {
                        Text(state.signatures[account.id].orEmpty().ifEmpty { "None" }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                )
            }
            Heading("Quick settings tiles")
            TileList(viewModel::tell)
            Heading("Security")
            val confirm = LocalConfirmOwner.current
            ListItem(
                headlineContent = { Text("App lock") },
                supportingContent = { Text("Asks for your fingerprint or screen lock after one minute away.") },
                trailingContent = {
                    Switch(state.lockOn, { on ->
                        confirm(if (on) "Turn on app lock" else "Turn off app lock") { viewModel.setLock(on) }
                    })
                },
            )
            ListItem(
                headlineContent = { Text("Show mails in widget") },
                supportingContent = { Text("Off: only the number is visible on the home screen.") },
                trailingContent = { Switch(state.widgetDetails, { viewModel.setWidgetDetails(it) }) },
            )
            Heading("Attachments")
            ListItem(
                headlineContent = { Text("Load attachments in advance") },
                supportingContent = { Text("They open right away, but use more data. Up to 15 MB per mail.") },
                trailingContent = { Switch(state.preloadFiles, { viewModel.setPreloadFiles(it) }) },
            )
            Heading("Accounts")
            state.accounts.forEach { account ->
                val canEdit = account.provider.auth == Auth.PASSWORD
                ListItem(
                    modifier = Modifier.clickable(enabled = canEdit) { editing = account },
                    headlineContent = { Text(account.email) },
                    supportingContent = { Text(account.provider.label + if (canEdit) ", tap to change password" else "") },
                    trailingContent = {
                        IconButton(onClick = { removing = account }) {
                            Icon(painterResource(R.drawable.trash), contentDescription = "Remove account")
                        }
                    },
                )
            }
        }
    }
    signing?.let { account ->
        var text by rememberSaveable(account.id) { mutableStateOf(state.signatures[account.id].orEmpty()) }
        AlertDialog(
            onDismissRequest = { signing = null },
            title = { Text("Signature") },
            text = {
                OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(account.email) }, minLines = 3, maxLines = 8)
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.setSignature(account, text)
                    signing = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { signing = null }) { Text("Cancel") } },
        )
    }
    editing?.let { account ->
        var password by remember(account.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("New password") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(account.email)
                    PasswordField(account.provider, password) { password = it }
                }
            },
            confirmButton = {
                TextButton(enabled = password.isNotBlank() && !state.busy, onClick = {
                    viewModel.changePassword(account, password)
                    editing = null
                }) { Text("Check and save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
    removing?.let { account ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove account?") },
            text = { Text("${account.email} will only be removed from this app. Nothing changes on the server.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeAccount(account)
                    removing = null
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddAccountScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    var provider by rememberSaveable { mutableStateOf(Provider.ICLOUD) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var login by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var clientId by rememberSaveable { mutableStateOf("") }
    var imapHost by rememberSaveable { mutableStateOf("") }
    var imapPort by rememberSaveable { mutableStateOf("993") }
    var smtpHost by rememberSaveable { mutableStateOf("") }
    var smtpPort by rememberSaveable { mutableStateOf("587") }

    val custom = provider == Provider.CUSTOM
    val microsoft = provider.auth == Auth.MICROSOFT
    val complete = '@' in email &&
        (if (microsoft) clientId.isNotBlank() else password.isNotBlank()) &&
        (!custom || (imapHost.isNotBlank() && smtpHost.isNotBlank() && imapPort.toIntOrNull() != null && smtpPort.toIntOrNull() != null))

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Add account") },
                navigationIcon = { if (state.accounts.isNotEmpty()) BackButton { viewModel.back() } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Provider.entries.forEach {
                    FilterChip(selected = provider == it, onClick = { provider = it }, label = { Text(it.label) })
                }
            }
            Text(provider.hint, style = MaterialTheme.typography.bodyMedium)
            Field("Your name (shown to recipients)", name) { name = it }
            Field("Email address", email, KeyboardType.Email) { email = it }
            if (!microsoft) {
                Field("User name (only if different)", login, KeyboardType.Email) { login = it }
                PasswordField(provider, password) { password = it }
            } else {
                Field("Client ID", clientId) { clientId = it }
            }
            if (custom) {
                ServerFields("IMAP", imapHost, { imapHost = it }, imapPort, { imapPort = it })
                ServerFields("SMTP", smtpHost, { smtpHost = it }, smtpPort, { smtpPort = it })
                Text("Ports 993 and 465 use SSL, all others STARTTLS.", style = MaterialTheme.typography.bodySmall)
            }
            state.deviceCode?.let { DeviceCodeCard(it.userCode, it.url) }
            Button(
                enabled = complete && !state.busy,
                onClick = {
                    val user = login.trim().ifBlank { email.trim() }
                    viewModel.addAccount(
                        Account(
                            id = UUID.randomUUID().toString(),
                            provider = provider,
                            name = name.trim(),
                            email = email.trim(),
                            imapUser = user,
                            smtpUser = user,
                            imap = if (custom) server(imapHost, imapPort) else provider.imap,
                            smtp = if (custom) server(smtpHost, smtpPort) else provider.smtp,
                            clientId = clientId.trim(),
                        ),
                        password,
                    )
                },
            ) { Text(if (state.busy) "Checking…" else if (microsoft) "Sign in" else "Check and save") }
        }
    }
}

private fun server(host: String, port: String): Server {
    val number = port.toInt()
    return Server(host.trim(), number, if (number == 993 || number == 465) Security.SSL else Security.STARTTLS)
}

@Composable
fun Heading(text: String) = Text(
    text, Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun SwipePicker(title: String, current: SwipeAction, onPick: (SwipeAction) -> Unit) =
    Picker(title, current.label, SwipeAction.entries.map { it.label }) { onPick(SwipeAction.entries[it]) }

@Composable
private fun Picker(title: String, current: String, options: List<String>, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        ListItem(
            modifier = Modifier.clickable { open = true },
            headlineContent = { Text(title) },
            supportingContent = { Text(current) },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { index, option ->
                DropdownMenuItem(text = { Text(option) }, onClick = {
                    onPick(index)
                    open = false
                })
            }
        }
    }
}

@Composable
private fun DeviceCodeCard(code: String, url: String) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Enter this code on the Microsoft page:")
            SelectionContainer { Text(code, style = MaterialTheme.typography.headlineMedium) }
            Button(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }) { Text("Open page") }
        }
    }
}

@Composable
private fun PasswordField(provider: Provider, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    Column {
        OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth(),
            label = { Text(if (provider == Provider.CUSTOM) "Password" else "App password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = if (looksWrong(provider, value)) {
                { Text("Apple app passwords look like this: xxxx-xxxx-xxxx-xxxx") }
            } else null,
        )
        provider.passwordUrl?.let { url ->
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }) { Text("Create app password") }
        }
    }
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType = KeyboardType.Text, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type),
    )
}

@Composable
private fun ServerFields(label: String, host: String, onHost: (String) -> Unit, port: String, onPort: (String) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(host, onHost, Modifier.weight(1f), label = { Text("$label server") }, singleLine = true)
        OutlinedTextField(
            port, onPort, Modifier.width(96.dp), label = { Text("Port") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
}
