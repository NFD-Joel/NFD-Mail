package com.xaytag.mail.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Auth
import com.xaytag.mail.core.Provider
import com.xaytag.mail.core.Security
import com.xaytag.mail.core.Server
import com.xaytag.mail.core.looksWrong
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    var removing by remember { mutableStateOf<Account?>(null) }
    var editing by remember { mutableStateOf<Account?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Konten") },
                navigationIcon = { BackButton { viewModel.back() } },
                actions = {
                    IconButton(onClick = { viewModel.show(Screen.AddAccount) }) {
                        Icon(Icons.Filled.Add, contentDescription = "Konto hinzufügen")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState())) {
            state.accounts.forEach { account ->
                val canEdit = account.provider.auth == Auth.PASSWORD
                ListItem(
                    modifier = Modifier.clickable(enabled = canEdit) { editing = account },
                    headlineContent = { Text(account.email) },
                    supportingContent = { Text(account.provider.label + if (canEdit) ", antippen für neues Passwort" else "") },
                    trailingContent = {
                        IconButton(onClick = { removing = account }) {
                            Icon(Icons.Filled.Delete, contentDescription = "Konto entfernen")
                        }
                    },
                )
            }
        }
    }
    editing?.let { account ->
        var password by remember(account.id) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("Neues Passwort") },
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
                }) { Text("Prüfen und speichern") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Abbrechen") } },
        )
    }
    removing?.let { account ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Konto entfernen?") },
            text = { Text("${account.email} wird nur aus der App entfernt. Auf dem Server ändert sich nichts.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeAccount(account)
                    removing = null
                }) { Text("Entfernen") }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Abbrechen") } },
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
                title = { Text("Konto hinzufügen") },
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
            Field("Dein Name (sehen Empfänger)", name) { name = it }
            Field("E-Mail-Adresse", email, KeyboardType.Email) { email = it }
            if (!microsoft) {
                Field("Benutzername (nur falls abweichend)", login, KeyboardType.Email) { login = it }
                PasswordField(provider, password) { password = it }
            } else {
                Field("Client-ID", clientId) { clientId = it }
            }
            if (custom) {
                ServerFields("IMAP", imapHost, { imapHost = it }, imapPort, { imapPort = it })
                ServerFields("SMTP", smtpHost, { smtpHost = it }, smtpPort, { smtpPort = it })
                Text("Port 993 und 465 nutzen SSL, alle anderen STARTTLS.", style = MaterialTheme.typography.bodySmall)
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
            ) { Text(if (state.busy) "Prüfe…" else if (microsoft) "Anmelden" else "Prüfen und speichern") }
        }
    }
}

private fun server(host: String, port: String): Server {
    val number = port.toInt()
    return Server(host.trim(), number, if (number == 993 || number == 465) Security.SSL else Security.STARTTLS)
}

@Composable
private fun DeviceCodeCard(code: String, url: String) {
    val context = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Diesen Code auf der Microsoft-Seite eingeben:")
            SelectionContainer { Text(code, style = MaterialTheme.typography.headlineMedium) }
            Button(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }) { Text("Seite öffnen") }
        }
    }
}

@Composable
private fun PasswordField(provider: Provider, value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    Column {
        OutlinedTextField(
            value, onChange, Modifier.fillMaxWidth(),
            label = { Text(if (provider == Provider.CUSTOM) "Passwort" else "App-Passwort") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = if (looksWrong(provider, value)) {
                { Text("Apple-App-Passwörter sehen so aus: xxxx-xxxx-xxxx-xxxx") }
            } else null,
        )
        provider.passwordUrl?.let { url ->
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }) { Text("App-Passwort erstellen") }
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
        OutlinedTextField(host, onHost, Modifier.weight(1f), label = { Text("$label-Server") }, singleLine = true)
        OutlinedTextField(
            port, onPort, Modifier.width(96.dp), label = { Text("Port") }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
}
