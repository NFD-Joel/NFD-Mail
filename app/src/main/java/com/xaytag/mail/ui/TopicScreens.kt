package com.xaytag.mail.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.ruleDomain
import com.xaytag.mail.core.topicOf

/** Kategorien, in denen gerade etwas liegt. Leere bleiben weg, damit die Zeile kurz ist. */
@Composable
fun TopicChips(state: UiState, viewModel: MailViewModel) {
    val counts = state.topicCounts
    if (counts.size < 2 && state.topic == null) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(state.topic == null, { viewModel.filter(null) }, { Text("All") })
        counts.forEach { (topic, unread) ->
            FilterChip(
                state.topic == topic.id,
                { viewModel.filter(if (state.topic == topic.id) null else topic.id) },
                { Text(if (unread > 0) "${topic.name}  $unread" else topic.name) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopicsScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    val topics = state.topics
    var name by rememberSaveable { mutableStateOf("") }
    Scaffold(
        topBar = { TopAppBar(title = { Text("Categories") }, navigationIcon = { BackButton { viewModel.back() } }) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState())) {
            ListItem(
                headlineContent = { Text("Sort mails into categories") },
                supportingContent = { Text("Only in this app. Nothing is moved on the server.") },
                trailingContent = { Switch(topics.on, { viewModel.setTopics(topics.copy(on = it)) }) },
            )
            if (!topics.on) return@Column
            Heading("Show these categories")
            topics.all.forEach { topic ->
                val own = topic.name.takeIf { it in topics.custom && topic.id.startsWith("own:") }
                ListItem(
                    headlineContent = { Text(topic.name) },
                    supportingContent = { Text(topic.hint) },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (own != null) {
                                IconButton(onClick = { viewModel.setTopics(topics.without(own)) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Remove ${topic.name}")
                                }
                            }
                            Switch(topic.id !in topics.hidden, { on ->
                                viewModel.setTopics(topics.copy(hidden = if (on) topics.hidden - topic.id else topics.hidden + topic.id))
                            })
                        }
                    },
                )
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(name, { name = it.take(30) }, Modifier.weight(1f), label = { Text("New category") }, singleLine = true)
                val clean = name.trim()
                TextButton(
                    enabled = clean.isNotEmpty() && topics.all.none { it.name.equals(clean, ignoreCase = true) },
                    onClick = {
                        viewModel.setTopics(topics.copy(custom = topics.custom + clean))
                        name = ""
                    },
                ) { Text("Add") }
            }
            Heading("Assigned senders")
            if (topics.rules.isEmpty()) {
                Text(
                    "Hold a mail in the list, then choose \"Change category\" in the menu.",
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            topics.rules.entries.sortedBy { it.key.substringAfter('@') }.forEach { (sender, id) ->
                ListItem(
                    headlineContent = { Text(if (sender.startsWith("@")) "Everyone $sender" else sender) },
                    supportingContent = { Text(topics.all.firstOrNull { it.id == id }?.name.orEmpty()) },
                    trailingContent = {
                        IconButton(onClick = { viewModel.setTopics(topics.copy(rules = topics.rules - sender)) }) {
                            Icon(Icons.Filled.Close, contentDescription = "Remove assignment for $sender")
                        }
                    },
                )
            }
        }
    }
}

/** Ordnet Absender dauerhaft einer Kategorie zu. */
@Composable
fun AssignDialog(mails: List<MailHeader>, state: UiState, viewModel: MailViewModel) {
    val senders = remember(mails) { mails.map { it.fromAddress.lowercase() }.filter { '@' in it }.distinct() }
    val domain = senders.map { ruleDomain(it) }.distinct().singleOrNull()
    var whole by remember(mails) { mutableStateOf(false) }
    val current = mails.map { topicOf(it, state.topics) }.distinct().singleOrNull()
    val keys = if (whole && domain != null) listOf("@$domain") else senders
    AlertDialog(
        onDismissRequest = { viewModel.cancelAssign() },
        title = { Text("Change category") },
        text = {
            Column {
                Text(if (senders.size == 1) "Applies to all mails from ${senders.first()}." else "Applies to all mails from these ${senders.size} senders.")
                if (domain != null) {
                    Row(Modifier.clickable { whole = !whole }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(whole, { whole = it })
                        Text("Everyone @$domain")
                    }
                }
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    state.topics.shown.forEach { topic ->
                        Text(
                            topic.name,
                            Modifier.fillMaxWidth().clickable { viewModel.assign(keys, senders, topic.id) }.padding(vertical = 12.dp),
                            color = if (topic.id == current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { viewModel.cancelAssign() }) { Text("Cancel") } },
        dismissButton = {
            if (senders.any { it in state.topics.rules } || domain != null && "@$domain" in state.topics.rules) {
                TextButton(onClick = { viewModel.assign(senders + listOfNotNull(domain?.let { "@$it" }), senders, null) }) { Text("Automatic") }
            }
        },
    )
}
