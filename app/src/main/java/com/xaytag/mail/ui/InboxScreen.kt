package com.xaytag.mail.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.SortMode
import com.xaytag.mail.core.arrange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val accountColors = listOf(
    Color(0xFF2A9D8F), Color(0xFFE76F51), Color(0xFF5B7DB1), Color(0xFFE0A526), Color(0xFF9B5DA8), Color(0xFF6A994E),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    var sortMenu by remember { mutableStateOf(false) }
    var collapsed by remember(state.selected, state.sort) { mutableStateOf(emptySet<String>()) }
    val sections = remember(state.mails, state.selected, state.sort, state.accounts) {
        arrange(state.visibleMails, state.sort, state.accounts)
    }
    val colors = remember(state.accounts) {
        state.accounts.mapIndexed { i, a -> a.id to accountColors[i % accountColors.size] }.toMap()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Posteingang") },
                actions = {
                    Box {
                        IconButton(onClick = { sortMenu = true }) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Sortierung")
                        }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            SortMode.entries.forEach { mode ->
                                DropdownMenuItem(
                                    text = {
                                        Text(mode.label, fontWeight = if (mode == state.sort) FontWeight.Bold else FontWeight.Normal)
                                    },
                                    onClick = {
                                        viewModel.sortBy(mode)
                                        sortMenu = false
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = { viewModel.show(Screen.Accounts) }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Konten")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { viewModel.compose() }) {
                Icon(Icons.Filled.Edit, contentDescription = "Neue Mail")
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            AccountChips(state, colors, viewModel)
            state.errors.forEach { (id, error) ->
                if (state.selected == null || state.selected == id) {
                    Text(
                        "${state.accounts.firstOrNull { it.id == id }?.email}: $error",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }
            PullToRefreshBox(
                isRefreshing = state.loading.any { state.selected == null || it == state.selected },
                onRefresh = { viewModel.refresh() },
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
                    sections.forEach { section ->
                        val open = section.id !in collapsed
                        item(key = "section:${section.id}") {
                            SectionHeader(section.title, section.unread, section.mails.size, open) {
                                collapsed = if (open) collapsed + section.id else collapsed - section.id
                            }
                        }
                        if (open) {
                            items(section.mails, key = { it.key }) { mail ->
                                MailRow(mail, colors[mail.accountId] ?: Color.Gray) { viewModel.open(mail) }
                                HorizontalDivider(Modifier.padding(start = 34.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                    item(key = "footer") {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            if (sections.isEmpty()) {
                                if (state.loading.isEmpty()) Text("Keine Mails")
                            } else {
                                TextButton(onClick = { viewModel.loadMore() }) { Text("Ältere laden") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountChips(state: UiState, colors: Map<String, Color>, viewModel: MailViewModel) {
    if (state.accounts.size < 2) return
    fun label(name: String, mails: List<MailHeader>): String {
        val unread = mails.count { !it.read }
        return if (unread > 0) "$name  $unread" else name
    }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = state.selected == null,
            onClick = { viewModel.select(null) },
            label = { Text(label("Alle", state.mails.values.flatten())) },
        )
        state.accounts.forEach { account ->
            FilterChip(
                selected = state.selected == account.id,
                onClick = { viewModel.select(account.id) },
                label = { Text(label(chipName(account, state.accounts), state.mails[account.id].orEmpty())) },
                leadingIcon = { Dot(colors[account.id] ?: Color.Gray) },
            )
        }
    }
}

/** Anbietername, bei mehreren Konten desselben Anbieters die Adresse. */
private fun chipName(account: Account, all: List<Account>): String =
    if (all.count { it.provider == account.provider } == 1 && account.provider.imap.host.isNotEmpty()) account.provider.label
    else account.email

@Composable
private fun Dot(color: Color) = Box(Modifier.size(10.dp).clip(CircleShape).background(color))

@Composable
private fun SectionHeader(title: String, unread: Int, total: Int, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        )
        Text(
            (if (unread > 0) "$unread neu, " else "") + "$total" + if (open) "" else " (zugeklappt)",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MailRow(mail: MailHeader, color: Color, onClick: () -> Unit) {
    val weight = if (mail.read) FontWeight.Normal else FontWeight.Bold
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Dot(color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(
                    mail.fromName.ifBlank { mail.fromAddress.ifBlank { "Unbekannt" } },
                    Modifier.weight(1f), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(shortDate(mail.dateMillis), style = MaterialTheme.typography.labelMedium)
            }
            Text(
                mail.subject.ifBlank { "(Kein Betreff)" }, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun shortDate(millis: Long): String {
    val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val pattern = when {
        date.toLocalDate() == today -> "HH:mm"
        date.year == today.year -> "d. MMM"
        else -> "dd.MM.yy"
    }
    return date.format(DateTimeFormatter.ofPattern(pattern))
}
