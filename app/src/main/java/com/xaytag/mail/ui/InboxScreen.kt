package com.xaytag.mail.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xaytag.mail.R
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Attachment
import com.xaytag.mail.core.Box as MailBox
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.Preview
import com.xaytag.mail.core.SortMode
import com.xaytag.mail.core.SwipeEffect
import com.xaytag.mail.core.arrange
import com.xaytag.mail.core.initials
import com.xaytag.mail.core.shortDate
import com.xaytag.mail.core.swipeEffect
import kotlin.math.abs
import kotlin.math.roundToInt

private val unreadBlue = Color(0xFF378ADD)

private val folders = listOf(Category.SENT, Category.DRAFTS, Category.ARCHIVE, Category.SPAM, Category.TRASH)

/** Was die Liste sich merkt, während man eine Mail liest. */
class InboxMemory {
    val list = LazyListState()
    var collapsed by mutableStateOf(emptySet<String>())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InboxScreen(state: UiState, viewModel: MailViewModel, snackbar: SnackbarHostState, memory: InboxMemory) {
    val rows = remember(
        state.lists, state.selected, state.accounts, state.category, state.kept, state.query, state.found,
        state.look.conversations, state.topics, state.topic, if (state.searching) state.previews else null,
    ) { state.rows.associateBy { it.head.key } }
    val sort = if (state.searching || state.sort == SortMode.TOPIC && !canSortByTopic(state)) SortMode.DATE else state.sort
    val sections = remember(rows, sort, state.topics) {
        arrange(rows.values.map { it.head }, sort, state.accounts, topics = state.topics)
    }
    val picking = state.picked.isNotEmpty()
    val showAccount = state.selected == null && state.accounts.size > 1

    Scaffold(
        topBar = { if (picking) PickBar(state, viewModel) else SearchBar(state, viewModel) },
        bottomBar = { BottomBar(state, viewModel) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (state.busy || state.uploads.isNotEmpty() || state.searchRunning) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.uploads.values.firstOrNull()?.let {
                Text(it, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
            state.errors.forEach { (id, error) ->
                if (state.selected == null || state.selected == id) {
                    Text(
                        "${state.accounts.firstOrNull { it.id == id }?.email}: $error",
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            PullToRefreshBox(
                isRefreshing = state.shownKeys.any { it in state.loading },
                onRefresh = { viewModel.refresh() },
                modifier = Modifier.fillMaxSize(),
            ) {
                // Halten und ziehen wählt mehrere aus, aber nur, was gerade aufgeklappt zu sehen ist.
                val order = remember(sections, memory.collapsed) {
                    sections.filter { it.id !in memory.collapsed }.flatMap { section -> section.mails.map { it.key } }
                }
                LazyColumn(
                    Modifier.fillMaxSize().dragSelect(memory.list, order, state.picked, { memory.list.keyAt(it) as? String }) { viewModel.setPicked(it) },
                    memory.list, PaddingValues(bottom = 24.dp),
                ) {
                    item(key = "title") {
                        Column {
                            TitleRow(state, viewModel)
                            TopicChips(state, viewModel)
                        }
                    }
                    sections.forEach { section ->
                        val open = section.id !in memory.collapsed
                        item(key = "section:${section.id}") {
                            SectionHeader(section.title, section.unread, section.mails.size, open) {
                                memory.collapsed = if (open) memory.collapsed + section.id else memory.collapsed - section.id
                            }
                        }
                        if (open) {
                            items(section.mails, key = { it.key }) { mail ->
                                val group = rows.getValue(mail.key)
                                SwipeRow(
                                    right = if (picking) null else swipeEffect(state.swipeRight, mail),
                                    left = if (picking) null else swipeEffect(state.swipeLeft, mail),
                                    onSwipe = { viewModel.swipe(group, it) },
                                ) {
                                    MailRow(
                                        mail = mail,
                                        count = group.size,
                                        place = if (mail.box != state.category.box) mail.box.label else null,
                                        preview = if (state.look.compact) null else state.previews[mail.key],
                                        compact = state.look.compact,
                                        accountName = if (showAccount) {
                                            state.accounts.firstOrNull { it.id == mail.accountId }?.let { chipName(it, state.accounts) }
                                        } else null,
                                        picked = mail.key in state.picked,
                                        onClick = { if (picking) viewModel.pick(group) else viewModel.open(group) },
                                        onPick = { viewModel.pick(group) },
                                        onFile = { file -> viewModel.openAttachment(mail, file, state.previews[mail.key]?.files.orEmpty()) },
                                    )
                                }
                                HorizontalDivider(Modifier.padding(start = 68.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                            }
                        }
                    }
                    item(key = "footer") {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val loading = state.shownKeys.any { it in state.loading }
                            if (sections.isEmpty()) {
                                Text(if (loading) "Loading…" else if (!state.searching) "No mails" else if (state.searchRunning) "Searching…" else "Nothing found")
                            }
                            if (state.searching) {
                                Text(
                                    state.searchNote ?: if (state.searchRunning) "Still searching on the server…"
                                    else "Up to 50 newest hits per folder, from ${state.searchBoxes.joinToString(", ") { it.label }}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (sections.isNotEmpty() && !state.searching) {
                                TextButton(onClick = { viewModel.loadMore() }, enabled = !loading) { Text("Load older") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchBar(state: UiState, viewModel: MailViewModel) {
    val focus = LocalFocusManager.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().height(48.dp)
            .clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 16.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        BasicTextField(
            state.query, { viewModel.search(it) }, Modifier.weight(1f).semantics { contentDescription = "Search mail" },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { field ->
                if (state.query.isEmpty()) Text("Search mail", color = MaterialTheme.colorScheme.onSurfaceVariant)
                field()
            },
        )
        if (state.query.isNotEmpty()) {
            IconButton(onClick = {
                viewModel.search("")
                focus.clearFocus()
            }) { Icon(Icons.Filled.Close, contentDescription = "Clear search") }
        }
        Box {
            val current = state.accounts.firstOrNull { it.id == state.selected }
            Avatar(
                if (current != null) initials(current.email) else "All", current?.email ?: "all", 36,
                Modifier.clip(CircleShape).clickable(onClickLabel = "Switch account") { menu = true },
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (state.accounts.size > 1) {
                    AccountItem("All accounts", state.accounts.sumOf { state.unread(it.id) }, state.selected == null) {
                        menu = false
                        viewModel.select(null)
                    }
                    state.accounts.forEach { account ->
                        AccountItem(account.email, state.unread(account.id), state.selected == account.id) {
                            menu = false
                            viewModel.select(account.id)
                        }
                    }
                    HorizontalDivider()
                }
                DropdownMenuItem(text = { Text("Settings") }, onClick = {
                    menu = false
                    viewModel.show(Screen.Accounts)
                })
            }
        }
    }
}

@Composable
private fun AccountItem(name: String, unread: Int, selected: Boolean, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(name, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    trailingIcon = { if (unread > 0) Text("$unread") },
    onClick = onClick,
)

/** Ersetzt die Suche, solange Mails ausgewählt sind. */
@Composable
private fun PickBar(state: UiState, viewModel: MailViewModel) {
    var menu by remember { mutableStateOf(false) }
    val groups = state.pickedRows
    val mails = groups.flatMap { it.mails }
    val anyUnread = groups.any { !it.head.read }
    Row(
        Modifier.background(MaterialTheme.colorScheme.secondaryContainer).statusBarsPadding().fillMaxWidth().height(64.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { viewModel.clearPicked() }) { Icon(Icons.Filled.Close, contentDescription = "Cancel selection") }
        Text("${groups.size}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
        IconButton(onClick = {
            viewModel.mark(groups, anyUnread)
            viewModel.clearPicked()
        }) {
            Icon(
                painterResource(if (anyUnread) R.drawable.ic_read else R.drawable.ic_unread),
                contentDescription = if (anyUnread) "Mark as read" else "Mark as unread",
            )
        }
        if (state.category.box != MailBox.ARCHIVE) {
            IconButton(onClick = { viewModel.move(mails, MailBox.ARCHIVE) }) {
                Icon(painterResource(R.drawable.ic_archive), contentDescription = "Archive")
            }
        }
        val inTrash = mails.isNotEmpty() && mails.all { it.box == MailBox.TRASH }
        IconButton(onClick = { if (inTrash) viewModel.askErase(mails) else viewModel.move(mails, MailBox.TRASH) }) {
            Icon(Icons.Filled.Delete, contentDescription = if (inTrash) "Delete forever" else "Move to Trash")
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "More") }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Select all") }, onClick = {
                    menu = false
                    viewModel.pickAll()
                })
                if (canSortByTopic(state)) {
                    DropdownMenuItem(text = { Text("Change category") }, onClick = {
                        menu = false
                        viewModel.askAssign(groups.map { it.head })
                    })
                }
                listOf(MailBox.INBOX, MailBox.SPAM).filter { it != state.category.box }.forEach { target ->
                    DropdownMenuItem(text = { Text("Move to ${target.label}") }, onClick = {
                        menu = false
                        viewModel.move(mails, target)
                    })
                }
            }
        }
    }
}

@Composable
private fun BottomBar(state: UiState, viewModel: MailViewModel) = NavigationBar {
    var menu by remember { mutableStateOf(false) }
    val unread = state.accounts.filter { state.selected == null || it.id == state.selected }.sumOf { state.unread(it.id) }
    NavigationBarItem(
        selected = state.category == Category.INBOX,
        onClick = { viewModel.show(Category.INBOX) },
        icon = {
            BadgedBox(badge = { if (unread > 0) Badge { Text(if (unread > 99) "99+" else "$unread") } }) {
                Icon(painterResource(R.drawable.ic_inbox), null)
            }
        },
        label = { Text("Inbox") },
    )
    NavigationBarItem(
        selected = state.category == Category.UNREAD,
        onClick = { viewModel.show(Category.UNREAD) },
        icon = { Icon(painterResource(R.drawable.ic_unread), null) },
        label = { Text("Unread") },
    )
    NavigationBarItem(
        selected = state.category in folders,
        onClick = { menu = true },
        icon = {
            Icon(painterResource(R.drawable.ic_folder), null)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                folders.forEach { category ->
                    DropdownMenuItem(
                        text = { Text(category.label, fontWeight = if (category == state.category) FontWeight.Bold else FontWeight.Normal) },
                        onClick = {
                            menu = false
                            viewModel.show(category)
                        },
                    )
                }
            }
        },
        label = { Text(if (state.category in folders) state.category.label else "Folders", maxLines = 1) },
    )
    NavigationBarItem(
        selected = false,
        onClick = { viewModel.compose() },
        icon = { Icon(Icons.Filled.Edit, null) },
        label = { Text("Write") },
    )
}

/** Kategorien gibt es nur für Empfangenes. */
private fun canSortByTopic(state: UiState) = state.topics.on && state.category.box == MailBox.INBOX

@Composable
private fun TitleRow(state: UiState, viewModel: MailViewModel) {
    var menu by remember { mutableStateOf(false) }
    val account = state.accounts.firstOrNull { it.id == state.selected }
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            (if (state.searching) "Results" else state.category.label) + if (account != null) ", ${chipName(account, state.accounts)}" else "",
            Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        val box = state.category.box
        if (!state.searching && (box == MailBox.TRASH || box == MailBox.SPAM)) {
            TextButton(onClick = { viewModel.askEmpty(box) }, enabled = !state.busy) { Text("Empty") }
        }
        if (!state.searching) Box {
            TextButton(onClick = { menu = true }) {
                Icon(painterResource(R.drawable.ic_sort), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text((if (state.sort == SortMode.TOPIC && !canSortByTopic(state)) SortMode.DATE else state.sort).label)
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                SortMode.entries.filter { it != SortMode.TOPIC || canSortByTopic(state) }.forEach { mode ->
                    DropdownMenuItem(
                        text = { Text(mode.label, fontWeight = if (mode == state.sort) FontWeight.Bold else FontWeight.Normal) },
                        onClick = {
                            menu = false
                            viewModel.sortBy(mode)
                        },
                    )
                }
            }
        }
    }
}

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
            enabled = right != null || left != null,
            onDragStopped = {
                val done = if (abs(offset) > width * 0.25f) (if (offset > 0) right else left) else null
                done?.let(onSwipe)
                animate(offset, 0f) { value, _ -> offset = value }
            },
        ),
    ) {
        if (effect != null) {
            // Volle Farbe erst, wenn Loslassen auch etwas auslöst.
            val color = if (armed) effect.color() else MaterialTheme.colorScheme.surfaceVariant
            val content2 = if (armed) Color.White else MaterialTheme.colorScheme.onSurfaceVariant
            Row(
                Modifier.matchParentSize().background(color).padding(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (offset > 0) Alignment.Start else Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val icon = effect.icon()
                if (icon != null) Icon(painterResource(icon), null, tint = content2) else Icon(Icons.Filled.Delete, null, tint = content2)
                Text(effect.label, color = content2)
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
private fun SectionHeader(title: String, unread: Int, total: Int, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            (if (unread > 0) "$unread new" else "$total") + if (open) "" else " (collapsed)",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Avatar(text: String, address: String, size: Int, modifier: Modifier = Modifier) {
    val (background, foreground) = avatarColor(address, LocalDark.current)
    Box(modifier.size(size.dp).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        Text(text, color = foreground, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MailRow(
    mail: MailHeader,
    count: Int,
    /** Ordner, wenn die Mail nicht aus dem gerade offenen stammt. */
    place: String?,
    preview: Preview?,
    compact: Boolean,
    accountName: String?,
    picked: Boolean,
    onClick: () -> Unit,
    onPick: () -> Unit,
    onFile: (Attachment) -> Unit,
) {
    val weight = if (mail.read) FontWeight.Normal else FontWeight.SemiBold
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth()
            .background(if (picked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            // Das Halten übernimmt dragSelect an der Liste, hier steht es nur für die Vorlesefunktion.
            .clickable(onClick = onClick)
            .semantics { onLongClick("Select") { onPick(); true } }
            .padding(horizontal = 16.dp, vertical = if (compact) 8.dp else 12.dp),
    ) {
        val circle = Modifier.clip(CircleShape).clickable(onClickLabel = "Select", onClick = onPick)
        if (picked) {
            Box(circle.size(40.dp).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Check, contentDescription = "Selected", tint = MaterialTheme.colorScheme.onPrimary)
            }
        } else {
            Avatar(initials(mail.person), mail.personAddress, 40, circle)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!mail.read) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(unreadBlue).semantics { contentDescription = "Unread" })
                    Spacer(Modifier.width(6.dp))
                }
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(mail.person, Modifier.weight(1f, fill = false), fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (count > 1) {
                        Text(
                            "$count",
                            Modifier.padding(start = 8.dp).clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(horizontal = 6.dp, vertical = 1.dp)
                                .semantics { contentDescription = "$count mails in this conversation" },
                            style = MaterialTheme.typography.labelSmall, color = muted,
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(shortDate(mail.dateMillis), style = MaterialTheme.typography.labelMedium, color = muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    mail.subject.ifBlank { "(No subject)" }, Modifier.weight(1f), fontWeight = weight,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                )
                if (place != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(place, style = MaterialTheme.typography.labelSmall, color = muted)
                }
                if (accountName != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        accountName, Modifier.widthIn(max = 120.dp), color = avatarColorText(mail.accountId), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (!preview?.text.isNullOrEmpty()) {
                Text(
                    preview?.text.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = muted,
                )
            }
            preview?.files?.firstOrNull()?.let { file ->
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f, fill = false).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable(onClickLabel = "Open attachment") { onFile(file) }.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(painterResource(R.drawable.ic_file), null, Modifier.size(14.dp), tint = muted)
                        Spacer(Modifier.width(6.dp))
                        Text(file.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium, color = muted)
                    }
                    if (preview.files.size > 1) Text("+${preview.files.size - 1}", style = MaterialTheme.typography.labelMedium, color = muted)
                }
            }
        }
    }
}

/** Schriftfarbe eines Kontos, lesbar auf dem Hintergrund der Liste. */
@Composable
private fun avatarColorText(id: String): Color {
    val dark = LocalDark.current
    // Die kräftige Farbe des Paares auf Hell, die blasse auf Dunkel.
    return avatarColor(id, dark).second
}
