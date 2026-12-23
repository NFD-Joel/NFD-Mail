package com.xaytag.mail.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.SortMode
import com.xaytag.mail.core.SwipeEffect
import com.xaytag.mail.core.arrange
import com.xaytag.mail.core.swipeEffect
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val unreadBlue = Color(0xFF1E88FF)

private val accountColors = listOf(
    Color(0xFF2A9D8F), Color(0xFFE76F51), Color(0xFF5B7DB1), Color(0xFFE0A526), Color(0xFF9B5DA8), Color(0xFF6A994E),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState) {
    var sortMenu by remember { mutableStateOf(false) }
    var collapsed by remember(state.selected, state.sort, state.category) { mutableStateOf(emptySet<String>()) }
    val sections = remember(state.lists, state.selected, state.sort, state.accounts, state.category) {
        arrange(state.visibleMails, state.sort, state.accounts)
    }
    val colors = remember(state.accounts) {
        state.accounts.mapIndexed { i, a -> a.id to accountColors[i % accountColors.size] }.toMap()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.category.label) },
                actions = {
                    Box {
                        IconButton(onClick = { sortMenu = true }) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Sort")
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
                        Icon(Icons.Filled.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { viewModel.compose() }) {
                Icon(Icons.Filled.Edit, contentDescription = "New mail")
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            state.uploads.values.firstOrNull()?.let { label ->
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    "$label Keep the app open.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            AccountChips(state, colors, viewModel)
            CategoryChips(state, viewModel)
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
                isRefreshing = state.shownKeys.any { it in state.loading },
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
                                SwipeRow(
                                    right = swipeEffect(state.swipeRight, mail),
                                    left = swipeEffect(state.swipeLeft, mail),
                                    onSwipe = { viewModel.swipe(mail, it) },
                                ) {
                                    val account = state.accounts.firstOrNull { it.id == mail.accountId }
                                        ?.takeIf { state.selected == null && state.accounts.size > 1 }
                                    MailRow(
                                        mail,
                                        account?.let { chipName(it, state.accounts) },
                                        colors[mail.accountId] ?: Color.Gray,
                                    ) { viewModel.open(mail) }
                                }
                                HorizontalDivider(Modifier.padding(start = 34.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            }
                        }
                    }
                    item(key = "footer") {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            if (sections.isEmpty()) {
                                Text(if (state.shownKeys.any { it in state.loading }) "Loading…" else "No mails")
                            } else {
                                TextButton(onClick = { viewModel.loadMore() }) { Text("Load older") }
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
    fun label(name: String, unread: Int) = if (unread > 0) "$name  $unread" else name
    ChipRow {
        FilterChip(
            selected = state.selected == null,
            onClick = { viewModel.select(null) },
            label = { Text(label("All", state.accounts.sumOf { state.unread(it.id) })) },
        )
        state.accounts.forEach { account ->
            FilterChip(
                selected = state.selected == account.id,
                onClick = { viewModel.select(account.id) },
                label = { Text(label(chipName(account, state.accounts), state.unread(account.id))) },
                leadingIcon = { Dot(colors[account.id] ?: Color.Gray) },
            )
        }
    }
}

@Composable
private fun CategoryChips(state: UiState, viewModel: MailViewModel) = ChipRow {
    Category.entries.forEach { category ->
        FilterChip(
            selected = state.category == category,
            onClick = { viewModel.show(category) },
            label = { Text(category.label) },
        )
    }
}

@Composable
private fun ChipRow(content: @Composable RowScope.() -> Unit) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    content = content,
)

/**
 * Zeile, die man nach links oder rechts wischen kann. Ausgelöst wird genau einmal, beim Loslassen,
 * und nur ab einem Viertel der Breite. Danach federt die Zeile zurück.
 */
@Composable
private fun SwipeRow(
    right: SwipeEffect?,
    left: SwipeEffect?,
    onSwipe: (SwipeEffect) -> Unit,
    content: @Composable () -> Unit,
) {
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(1) }
    val effect = if (offset > 0) right else if (offset < 0) left else null
    val armed = abs(offset) > width * 0.25f
    Box(
        Modifier.fillMaxWidth().onSizeChanged { width = it.width }.draggable(
            state = rememberDraggableState { delta ->
                offset = (offset + delta).coerceIn(
                    if (left == null) 0f else -width.toFloat(),
                    if (right == null) 0f else width.toFloat(),
                )
            },
            orientation = Orientation.Horizontal,
            onDragStopped = {
                val done = if (abs(offset) > width * 0.25f) (if (offset > 0) right else left) else null
                done?.let(onSwipe)
                animate(offset, 0f) { value, _ -> offset = value }
            },
        ),
    ) {
        if (effect != null) {
            Box(
                Modifier.matchParentSize()
                    .background(if (armed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 24.dp),
                contentAlignment = if (offset > 0) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Text(
                    effect.label,
                    color = if (armed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Box(Modifier.offset { IntOffset(offset.roundToInt(), 0) }.background(MaterialTheme.colorScheme.background)) { content() }
    }
}

/** Anbietername, bei mehreren Konten desselben Anbieters die Adresse. */
private fun chipName(account: Account, all: List<Account>): String =
    if (all.count { it.provider == account.provider } == 1 && account.provider.imap.host.isNotEmpty()) account.provider.label
    else account.email

@Composable
private fun Dot(color: Color, modifier: Modifier = Modifier) = Box(modifier.size(10.dp).clip(CircleShape).background(color))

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
            (if (unread > 0) "$unread new, " else "") + "$total" + if (open) "" else " (collapsed)",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MailRow(mail: MailHeader, accountName: String?, accountColor: Color, onClick: () -> Unit) {
    val weight = if (mail.read) FontWeight.Normal else FontWeight.Bold
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Blauer Punkt nur bei ungelesenen Mails. Der Platz bleibt frei, damit alles auf einer Linie steht.
        Box(Modifier.size(10.dp)) {
            if (!mail.read) Dot(unreadBlue, Modifier.semantics { contentDescription = "Unread" })
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(
                    mail.person,
                    Modifier.weight(1f), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.width(8.dp))
                Text(shortDate(mail.dateMillis), style = MaterialTheme.typography.labelMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    mail.subject.ifBlank { "(No subject)" }, Modifier.weight(1f), fontWeight = weight,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (accountName != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        accountName, Modifier.widthIn(max = 120.dp), color = accountColor, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
    }
}

private fun shortDate(millis: Long): String {
    val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val pattern = when {
        date.toLocalDate() == today -> "HH:mm"
        date.year == today.year -> "d MMM"
        else -> "d MMM yyyy"
    }
    return date.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))
}
