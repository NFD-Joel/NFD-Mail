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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.launch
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

private val folders = listOf(Category.INBOX, Category.SENT, Category.DRAFTS, Category.ARCHIVE, Category.SPAM, Category.TRASH)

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
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var searching by rememberSaveable { mutableStateOf(false) }
    BackHandler(searching && state.query.isEmpty()) { searching = false }
    BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }

    ModalNavigationDrawer({ FolderDrawer(state, viewModel) { scope.launch { drawer.close() } } }, drawerState = drawer, gesturesEnabled = drawer.isOpen) { Scaffold(
        topBar = { InboxHeader(state, viewModel, searching || state.query.isNotEmpty(), { searching = it }) { scope.launch { drawer.open() } } },
        bottomBar = { if (picking) PickActions(state, viewModel) },
        floatingActionButton = {
            if (!picking) FloatingActionButton(
                { viewModel.compose() }, Modifier.size(64.dp), RoundedCornerShape(22.dp), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer,
                FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
            ) { Icon(painterResource(R.drawable.edit), "Write", Modifier.size(28.dp)) }
        },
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
                    memory.list, PaddingValues(bottom = 110.dp),
                ) {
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
}

/** Großer Titel, Filter und Suche. Beim Auswählen gleich hoch, damit die Liste nicht unter dem Finger wegspringt. */
@Composable
private fun InboxHeader(state: UiState, viewModel: MailViewModel, searching: Boolean, onSearch: (Boolean) -> Unit, onMenu: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val count = state.pickedRows.size
    val inbox = state.category.box == MailBox.INBOX
    Column(Modifier.background(colors.background).statusBarsPadding().padding(top = 10.dp, bottom = 6.dp)) {
        Row(Modifier.heightIn(min = 52.dp).padding(end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            when {
                count > 0 -> {
                    IconButton({ viewModel.clearPicked() }, Modifier.padding(start = 6.dp)) { Icon(painterResource(R.drawable.close), "Cancel selection") }
                    Text("$count selected", Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.titleLarge)
                    TextButton({ viewModel.pickAll() }) { Text("Select all") }
                }
                searching -> SearchField(state, viewModel) { onSearch(false) }
                else -> {
                    val account = state.accounts.firstOrNull { it.id == state.selected }
                    Column(Modifier.weight(1f).padding(start = 20.dp)) {
                        Text(if (inbox) "Inbox" else state.category.label, style = MaterialTheme.typography.headlineLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (account != null && state.accounts.size > 1) Text(account.email, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    val box = state.category.box
                    if (box == MailBox.TRASH || box == MailBox.SPAM) TextButton({ viewModel.askEmpty(box) }, enabled = !state.busy) { Text("Empty") }
                    IconButton({ onSearch(true) }) { Icon(painterResource(R.drawable.search), "Search mail") }
                    SortButton(state, viewModel)
                    IconButton(onMenu) { Icon(painterResource(R.drawable.menu), "Folders and accounts") }
                }
            }
        }
        if (inbox && !searching) {
            val unread = state.accounts.filter { state.selected == null || it.id == state.selected }.sumOf { state.unread(it.id) }
            val only = state.category == Category.UNREAD
            Row(
                Modifier.fillMaxWidth().alpha(if (count > 0) 0.4f else 1f).horizontalScroll(rememberScrollState()).padding(20.dp, 8.dp, 20.dp, 4.dp),
                Arrangement.spacedBy(8.dp),
            ) {
                Choice("All", !only && state.topic == null, count == 0) { viewModel.filter(null); viewModel.show(Category.INBOX) }
                Choice(if (unread > 0) "Unread  $unread" else "Unread", only, count == 0) { viewModel.show(if (only) Category.INBOX else Category.UNREAD) }
                val topics = state.topicCounts
                if (topics.size >= 2 || state.topic != null) topics.forEach { (topic, new) ->
                    Choice(if (new > 0) "${topic.name}  $new" else topic.name, state.topic == topic.id, count == 0) { viewModel.filter(if (state.topic == topic.id) null else topic.id) }
                }
            }
        }
    }
}

@Composable
private fun RowScope.SearchField(state: UiState, viewModel: MailViewModel, onClose: () -> Unit) {
    val keyboard = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (state.query.isEmpty()) focus.requestFocus() }
    IconButton({ viewModel.search(""); keyboard.clearFocus(); onClose() }, Modifier.padding(start = 6.dp)) { Icon(painterResource(R.drawable.back), "Close search") }
    BasicTextField(
        state.query, { viewModel.search(it) }, Modifier.weight(1f).padding(horizontal = 6.dp).focusRequester(focus).semantics { contentDescription = "Search mail" },
        singleLine = true,
        textStyle = MaterialTheme.typography.titleMedium.copy(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Normal),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard.clearFocus() }),
        decorationBox = { field ->
            if (state.query.isEmpty()) Text("Search all mail", color = MaterialTheme.colorScheme.onSurfaceVariant)
            field()
        },
    )
    if (state.query.isNotEmpty()) IconButton({ viewModel.search(""); focus.requestFocus() }) { Icon(painterResource(R.drawable.close), "Clear search") }
}

@Composable
private fun SortButton(state: UiState, viewModel: MailViewModel) = Box {
    var menu by remember { mutableStateOf(false) }
    val now = if (state.sort == SortMode.TOPIC && !canSortByTopic(state)) SortMode.DATE else state.sort
    IconButton({ menu = true }) { Icon(painterResource(R.drawable.ic_sort), "Sort: ${now.label}", tint = if (now == SortMode.DATE) LocalContentColor.current else MaterialTheme.colorScheme.primary) }
    DropdownMenu(menu, { menu = false }) {
        SortMode.entries.filter { it != SortMode.TOPIC || canSortByTopic(state) }.forEach { mode ->
            DropdownMenuItem(
                { Text(mode.label, fontWeight = if (mode == now) FontWeight.Bold else FontWeight.Normal) },
                { menu = false; viewModel.sortBy(mode) },
                trailingIcon = if (mode == now) ({ Icon(painterResource(R.drawable.check), null) }) else null,
            )
        }
    }
}

/** Was mit den ausgewählten Mails geht, direkt sichtbar. */
@Composable
private fun PickActions(state: UiState, viewModel: MailViewModel) {
    var menu by remember { mutableStateOf(false) }
    val groups = state.pickedRows
    val mails = groups.flatMap { it.mails }
    val anyUnread = groups.any { !it.head.read }
    val inTrash = mails.isNotEmpty() && mails.all { it.box == MailBox.TRASH }
    Actions {
        Action(if (anyUnread) R.drawable.ic_read else R.drawable.ic_unread, if (anyUnread) "Read" else "Unread") {
            viewModel.mark(groups, anyUnread)
            viewModel.clearPicked()
        }
        if (state.category.box != MailBox.ARCHIVE) Action(R.drawable.ic_archive, "Archive") { viewModel.move(mails, MailBox.ARCHIVE) }
        if (canSortByTopic(state)) Action(R.drawable.tag, "Category") { viewModel.askAssign(groups.map { it.head }) }
        Box(Modifier.weight(1f)) {
            Row { Action(R.drawable.ic_folder, "Move") { menu = true } }
            DropdownMenu(menu, { menu = false }) {
                listOf(MailBox.INBOX, MailBox.SPAM).filter { it != state.category.box }.forEach { target ->
                    DropdownMenuItem({ Text("Move to ${target.label}") }, { menu = false; viewModel.move(mails, target) })
                }
            }
        }
        Action(R.drawable.trash, if (inTrash) "Erase" else "Delete") { if (inTrash) viewModel.askErase(mails) else viewModel.move(mails, MailBox.TRASH) }
    }
}

@Composable
private fun FolderDrawer(state: UiState, viewModel: MailViewModel, close: () -> Unit) = ModalDrawerSheet {
    @Composable fun entry(name: String, icon: Int, on: Boolean, count: Int, work: () -> Unit) = NavigationDrawerItem(
        { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) }, on, { close(); work() }, Modifier.padding(horizontal = 12.dp),
        icon = { Icon(painterResource(icon), null) }, badge = { if (count > 0) Text("$count") }, shape = RoundedCornerShape(16.dp),
    )
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Text("NFD Mail", Modifier.padding(28.dp, 22.dp, 28.dp, 12.dp), style = MaterialTheme.typography.titleLarge)
        val shown = state.accounts.filter { state.selected == null || it.id == state.selected }.sumOf { state.unread(it.id) }
        folders.forEach { category ->
            val icon = when (category) {
                Category.SENT -> R.drawable.send
                Category.DRAFTS -> R.drawable.draft
                Category.ARCHIVE -> R.drawable.ic_archive
                Category.SPAM -> R.drawable.spam
                Category.TRASH -> R.drawable.trash
                else -> R.drawable.ic_inbox
            }
            entry(category.label, icon, state.category.box == category.box, if (category == Category.INBOX) shown else 0) { viewModel.show(category) }
        }
        if (state.accounts.size > 1) {
            HorizontalDivider(Modifier.padding(28.dp, 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
            entry("All accounts", R.drawable.account, state.selected == null, state.accounts.sumOf { state.unread(it.id) }) { viewModel.select(null) }
            state.accounts.forEach { a -> entry(a.email, R.drawable.account, state.selected == a.id, state.unread(a.id)) { viewModel.select(a.id) } }
        }
        HorizontalDivider(Modifier.padding(28.dp, 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
        entry("Settings", R.drawable.settings, false, 0) { viewModel.show(Screen.Accounts) }
    }
}

/** Kategorien gibt es nur für Empfangenes. */
private fun canSortByTopic(state: UiState) = state.topics.on && state.category.box == MailBox.INBOX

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
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp)).onSizeChanged { width = it.width }.draggable(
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
                Icon(painterResource(effect.icon()), null, tint = content2)
                Text(effect.label, color = content2)
            }
        }
        Box(Modifier.offset { IntOffset(offset.roundToInt(), 0) }.background(MaterialTheme.colorScheme.surfaceContainerLow)) { content() }
    }
}

/** Anbietername, bei mehreren Konten desselben Anbieters die Adresse. */
private fun chipName(account: Account, all: List<Account>): String =
    if (all.count { it.provider == account.provider } == 1 && account.provider.imap.host.isNotEmpty()) account.provider.label
    else account.email

@Composable
private fun SectionHeader(title: String, unread: Int, total: Int, open: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(20.dp, 12.dp, 20.dp, 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            (if (unread > 0) "$unread new" else "$total") + if (open) "" else " (collapsed)",
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Avatar(text: String, address: String, modifier: Modifier = Modifier) =
    Box(modifier.size(44.dp).background(avatarColor(address)), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
            .background(if (picked) markColor() else Color.Transparent)
            // Das Halten übernimmt dragSelect an der Liste, hier steht es nur für die Vorlesefunktion.
            .clickable(onClick = onClick)
            .semantics { onLongClick("Select") { onPick(); true } }
            .padding(horizontal = 16.dp, vertical = if (compact) 9.dp else 14.dp),
    ) {
        val circle = Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Select", onClick = onPick)
        if (picked) {
            Box(circle.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.check), contentDescription = "Selected", tint = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        } else {
            Avatar(initials(mail.person), mail.personAddress, circle)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(mail.person, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.titleMedium, fontWeight = if (mail.read) FontWeight.Medium else FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                if (!mail.read) {
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).semantics { contentDescription = "Unread" })
                }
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
                    Box(Modifier.size(8.dp).background(accountColor(mail.accountId), RoundedCornerShape(3.dp)))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        accountName, Modifier.widthIn(max = 120.dp), color = muted, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (!preview?.text.isNullOrEmpty()) {
                Text(
                    preview?.text.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium, color = muted,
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
