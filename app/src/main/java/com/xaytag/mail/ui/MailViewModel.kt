package com.xaytag.mail.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Auth
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.Attachment
import com.xaytag.mail.core.Contact
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.contactsFrom
import com.xaytag.mail.core.tidyRecipients
import com.xaytag.mail.core.DraftFile
import com.xaytag.mail.core.ListKey
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailGroup
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.conversations
import com.xaytag.mail.core.groupMails
import com.xaytag.mail.core.startOf
import com.xaytag.mail.core.withoutCopies
import com.xaytag.mail.core.Preview
import com.xaytag.mail.core.ThemeMode
import com.xaytag.mail.core.Topic
import com.xaytag.mail.core.TopicSettings
import com.xaytag.mail.core.topicOf
import com.xaytag.mail.core.unsubscribeDraft
import com.xaytag.mail.core.unsubscribeOf
import com.xaytag.mail.core.matches
import com.xaytag.mail.core.previewOf
import com.xaytag.mail.core.ReadChanges
import com.xaytag.mail.core.SortMode
import com.xaytag.mail.core.SwipeAction
import com.xaytag.mail.core.SwipeEffect
import com.xaytag.mail.core.cleanPassword
import com.xaytag.mail.core.continueDraft
import com.xaytag.mail.core.filesFrom
import com.xaytag.mail.core.forwardDraft
import com.xaytag.mail.core.isImage
import com.xaytag.mail.core.mailsFor
import com.xaytag.mail.core.mergeLoaded
import com.xaytag.mail.core.replyDraft
import com.xaytag.mail.App
import com.xaytag.mail.data.DeviceCode
import com.xaytag.mail.data.Lane
import com.xaytag.mail.data.MailFormat
import com.xaytag.mail.data.MailService
import com.xaytag.mail.data.MicrosoftAuth
import com.xaytag.mail.data.Outcome
import com.xaytag.mail.data.UnreadWidget
import com.xaytag.mail.data.Unsubscriber
import com.xaytag.mail.data.explain
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import javax.mail.internet.AddressException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Inbox : Screen
    data object Accounts : Screen
    data object AddAccount : Screen
    data object Topics : Screen
    data class Read(val mail: MailHeader) : Screen
    data class Compose(val from: Screen) : Screen
    data class Images(val mail: MailHeader, val images: List<Attachment>, val start: Int, val from: Screen) : Screen
}

data class Undo(val mails: List<MailHeader>, val to: Box)

/** Rückfrage vor dem endgültigen Löschen: einzelne Mails oder ein ganzer Ordner. */
data class Erase(
    val mails: List<MailHeader> = emptyList(),
    val box: Box = Box.TRASH,
    val folders: Map<String, MailService.Contents> = emptyMap(),
) {
    val count: Int get() = if (folders.isEmpty()) mails.size else folders.values.sumOf { it.count }
}

data class Look(
    val theme: ThemeMode = ThemeMode.SYSTEM, val black: Boolean = false, val compact: Boolean = false,
    val conversations: Boolean = true, val accents: Boolean = true,
)

/** [recall]: Entwurf, dessen Versand sich noch [recallMs] lang zurückholen lässt. */
data class Notice(val text: String, val undo: Undo? = null, val recall: Draft? = null, val recallMs: Long = 0)

data class UiState(
    val accounts: List<Account> = emptyList(),
    val lists: Map<ListKey, List<MailHeader>> = emptyMap(),
    /** null = alle Konten */
    val selected: String? = null,
    val category: Category = Category.INBOX,
    /** Unter "Unread" geänderte Mails, die bis zum Kategoriewechsel sichtbar bleiben. */
    val kept: Map<String, MailHeader> = emptyMap(),
    val sort: SortMode = SortMode.DATE,
    val swipeRight: SwipeAction = SwipeAction.TOGGLE_READ,
    val swipeLeft: SwipeAction = SwipeAction.TRASH,
    val loading: Set<ListKey> = emptySet(),
    val errors: Map<String, String> = emptyMap(),
    val screen: Screen = Screen.Inbox,
    val body: MailBody? = null,
    val draft: Draft? = null,
    /** Stand beim Öffnen, um zu erkennen, ob etwas geändert wurde. */
    val draftStart: Draft? = null,
    val askSaveDraft: Boolean = false,
    val busy: Boolean = false,
    val deviceCode: DeviceCode? = null,
    val notice: Notice? = null,
    /** Was gerade im Hintergrund hochgeladen wird, nach Kennung des Entwurfs. */
    val uploads: Map<String, String> = emptyMap(),
    val preloadFiles: Boolean = true,
    val previews: Map<String, Preview> = emptyMap(),
    /** Ausgewählte Mails, nach Kennung. */
    val picked: Set<String> = emptySet(),
    val query: String = "",
    /** Treffer der Suche auf dem Server. */
    val found: List<MailHeader> = emptyList(),
    val searchRunning: Boolean = false,
    val searchNote: String? = null,
    val erase: Erase? = null,
    val topics: TopicSettings = TopicSettings(),
    /** Gewählte Kategorie, null = alle. */
    val topic: String? = null,
    /** Mails, deren Absender gerade zugeordnet werden. */
    val assign: List<MailHeader> = emptyList(),
    val signatures: Map<String, String> = emptyMap(),
    val undoSeconds: Int = 10,
    val locked: Boolean = false,
    val lockOn: Boolean = false,
    val widgetDetails: Boolean = true,
    val look: Look = Look(),
) {
    val shownKeys: List<ListKey>
        get() = accounts.filter { selected == null || it.id == selected }.map { ListKey(it.id, category) }

    val searching: Boolean get() = query.isNotBlank()

    /** Die Suche geht über den aktuellen Ordner hinaus, aber nicht ungefragt in Papierkorb und Spam. */
    val searchBoxes: List<Box> get() = (listOf(Box.INBOX, Box.SENT, Box.ARCHIVE) + category.box).distinct()

    private val visibleMails: List<MailHeader>
        get() {
            if (!searching) return shownKeys.flatMap { mailsFor(lists, it, kept.values) }
            val ids = shownKeys.map { it.accountId }
            val local = lists.filterKeys { it.accountId in ids && it.category.box in searchBoxes }.values.flatten()
                .filter { matches(it, previews[it.key], query) }
            return withoutCopies(local + found.filter { it.accountId in ids })
        }

    /** Unterhaltungen über alle Ordner hinweg, ohne Papierkorb, Spam und Entwürfe. */
    private val threads: Map<String, List<MailHeader>> by lazy {
        if (!look.conversations) return@lazy emptyMap()
        val apart = setOf(Box.TRASH, Box.SPAM, Box.DRAFTS)
        val related = lists.filterKeys { it.category.box !in apart }.values.flatten() + kept.values
        conversations(related.filter { it.box !in apart } + found.filter { it.box !in apart })
    }

    /** Die Zeilen der Liste. Suchtreffer stehen einzeln, damit klar ist, welche Mail gemeint ist. */
    private val everyRow: List<MailGroup> by lazy {
        if (searching || !look.conversations) visibleMails.distinctBy { it.key }.map { MailGroup(it, listOf(it), 1) }
        else groupMails(visibleMails, threads)
    }

    /** Einsortiert wird nur Empfangenes: Posteingang und Ungelesene. */
    private val sorting: Boolean get() = topics.on && !searching && category.box == Box.INBOX

    private val byTopic: Map<String, List<MailGroup>> by lazy {
        if (sorting) everyRow.groupBy { topicOf(it.head, topics) } else emptyMap()
    }

    val rows: List<MailGroup> get() = if (sorting && topic != null) byTopic[topic].orEmpty() else everyRow

    /** Kategorien mit Inhalt und wie viele Einträge darin ungelesen sind. */
    val topicCounts: List<Pair<Topic, Int>>
        get() = if (!sorting) emptyList() else topics.shown.filter { it.id in byTopic || it.id == topic }
            .map { it to byTopic[it.id].orEmpty().count { row -> !row.head.read } }

    fun conversation(mail: MailHeader): List<MailHeader> = threads[mail.key] ?: listOf(mail)

    val pickedRows: List<MailGroup> get() = rows.filter { it.head.key in picked }

    fun unread(accountId: String): Int = mailsFor(lists, ListKey(accountId, Category.UNREAD)).size
}

private const val UNIFIED = "alle"
private const val PAGE = 50

/** Erst nach dieser Zeit im Hintergrund verlangt die App-Sperre wieder den Fingerabdruck. */
private const val LOCK_AFTER_MS = 60_000L

/** So viele der neuesten Mails werden vorab geladen, damit sie sich sofort öffnen. */
private const val PRELOAD_MAILS = 25

/** Bis zu dieser Größe werden Anhänge beim Lesen einer Mail schon geladen. */
private const val PRELOAD_LIMIT = 15_000_000L

/** So lange gilt eine Kategorie beim Wechseln als aktuell. Herunterziehen lädt immer neu. */
private const val FRESH_MS = 30_000L

class MailViewModel(app: Application) : AndroidViewModel(app) {
    private val shared = app as App
    private val store = shared.store
    private val service = shared.service
    private val files = shared.files
    private val downloads = shared.downloads
    private val outbox = shared.outbox
    private val saved = shared.bodies
    private var awakeAt = System.currentTimeMillis()
    private var leftAt = SystemClock.elapsedRealtime()
    private var autosave: Job? = null

    /** Unfertige Mails, die sich öffnen, sobald das Schreibfenster frei ist. */
    private val waiting = ArrayDeque<Draft>()
    private val restored = CompletableDeferred<Unit>()

    /** Zuletzt gelesene Mails, damit sie beim zweiten Mal sofort da sind. */
    private val bodies = object : LinkedHashMap<String, MailBody>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MailBody>?) = size > 40
    }
    private val limits = mutableMapOf<ListKey, Int>()

    /** Gerade verschobene Mails. Eine parallel laufende Aktualisierung soll sie nicht zurückbringen. */
    private val moved = mutableSetOf<String>()
    private val readChanges = ReadChanges()
    private val loadedAt = mutableMapOf<ListKey, Long>()
    private val preloaded = mutableSetOf<String>()
    private val preloading = mutableSetOf<String>()
    private var searchJob: Job? = null
    private var setupJob: Job? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        val accounts = store.accounts()
        _state.value = UiState(
            accounts = accounts,
            lists = accounts.associate { ListKey(it.id, Category.INBOX) to store.cachedHeaders(ListKey(it.id, Category.INBOX)).orEmpty() },
            swipeRight = store.swipeRight(),
            swipeLeft = store.swipeLeft(),
            preloadFiles = store.preloadFiles,
            locked = store.lock,
            signatures = accounts.associate { it.id to store.signature(it.id) },
            undoSeconds = store.undoSeconds,
            topics = store.topics,
            lockOn = store.lock,
            widgetDetails = store.widgetDetails,
            look = Look(store.theme, store.black, store.compact, store.conversations, store.accents),
            sort = store.sortMode(UNIFIED),
            screen = if (accounts.isEmpty()) Screen.AddAccount else Screen.Inbox,
        )
        viewModelScope.launch {
            // Die übrigen Kategorien aus dem Speicher, damit sie beim Antippen sofort da sind.
            val rest = io {
                accounts.flatMap { a -> Category.entries.map { ListKey(a.id, it) } }
                    .filter { it.category != Category.INBOX }
                    .mapNotNull { key -> store.cachedHeaders(key)?.let { key to it } }
            }
            _state.update { s ->
                s.copy(lists = rest.toMap().filterKeys { key -> s.accounts.any { it.id == key.accountId } } + s.lists)
            }
            try { restoreDraft() } finally { restored.complete(Unit) }
            launch { accounts.forEach { loadPreviews(it.id) } }
            refresh()
            warm()
            launch { outbox.uploads.collect { running -> _state.update { it.copy(uploads = running) } } }
            outbox.outcomes.collect { list -> list.forEach(::finish) }
        }
    }

    /** Beim Zurückkehren in die App: Listen auffrischen und Verbindungen aufbauen, bevor man etwas antippt. */
    fun wake() {
        // Kurz etwas anderes öffnen, etwa die Dateiauswahl, soll nicht gleich sperren.
        if (state.value.lockOn && SystemClock.elapsedRealtime() - leftAt > LOCK_AFTER_MS) {
            _state.update { it.copy(locked = true, askSaveDraft = false, erase = null) }
        }
        val now = System.currentTimeMillis()
        if (now - awakeAt < 60_000) return
        awakeAt = now
        refresh()
        warm()
    }

    fun asleep() {
        awakeAt = System.currentTimeMillis()
        leftAt = SystemClock.elapsedRealtime()
    }

    fun unlock() = _state.update { it.copy(locked = false) }

    /** Beim Einschalten zeigt auch das Widget nur noch die Zahl, sonst wäre die Sperre halb offen. */
    fun setLock(on: Boolean) {
        store.lock = on
        _state.update { it.copy(lockOn = on) }
        if (on) setWidgetDetails(false)
    }

    fun setWidgetDetails(on: Boolean) {
        store.widgetDetails = on
        _state.update { it.copy(widgetDetails = on) }
        viewModelScope.launch { io { UnreadWidget.draw(shared) } }
    }

    fun tell(text: String) = _state.update { it.copy(notice = Notice(text)) }

    // --- Endgültig löschen ---

    fun askErase(mails: List<MailHeader>) = _state.update { it.copy(erase = Erase(mails)) }

    /** Fragt erst den Server, wie viel im Ordner liegt, damit die Rückfrage die echte Zahl nennt. */
    fun askEmpty(box: Box) = busy {
        val accounts = state.value.shownKeys.mapNotNull { account(it.accountId) }
        val folders = io { accounts.associate { it.id to service.contents(it, box) } }.filterValues { it.count > 0 }
        _state.update {
            if (folders.isEmpty()) it.copy(notice = Notice("${box.label} is already empty")) else it.copy(erase = Erase(box = box, folders = folders))
        }
    }

    fun cancelErase() = _state.update { it.copy(erase = null) }

    fun confirmErase() {
        val erase = state.value.erase ?: return
        _state.update { it.copy(erase = null, picked = emptySet()) }
        if ((state.value.screen as? Screen.Read)?.mail?.key in erase.mails.map { it.key }) back()
        val hidden = if (erase.folders.isEmpty()) erase.mails else state.value.lists
            .filterKeys { it.accountId in erase.folders && it.category.box == erase.box }.values.flatten()
            .filter { mail -> mail.uid <= erase.folders.getValue(mail.accountId).lastUid }
        val keys = hidden.map { it.key }.toSet()
        moved += keys
        _state.update { s ->
            s.copy(
                lists = s.lists.mapValues { (_, list) -> list.filterNot { it.key in keys } },
                found = s.found.filterNot { it.key in keys },
            )
        }
        action(onError = {
            // Was wirklich noch da ist, weiß nur der Server.
            moved -= keys
            refresh()
        }) {
            io {
                if (erase.folders.isEmpty()) groups(erase.mails).forEach { group ->
                    account(group.first().accountId)?.let { service.deleteForever(it, group) }
                } else erase.folders.forEach { (id, contents) -> account(id)?.let { service.empty(it, erase.box, contents) } }
            }
            _state.update { it.copy(notice = Notice(if (erase.count == 1) "Deleted" else "Deleted ${erase.count} mails")) }
            hidden.map { it.accountId }.distinct().forEach { saveCache(it) }
            erase.folders.keys.forEach { expire(it, erase.box) }
            if (erase.folders.isNotEmpty()) refresh()
        }
    }

    /** Ein mailto-Link öffnet das Schreibfenster. */
    fun composeTo(address: String) {
        val s = state.value
        startDraft(Draft(s.selected ?: s.accounts.firstOrNull()?.id ?: return, to = address))
    }

    private fun warm() = state.value.accounts.forEach { account ->
        viewModelScope.launch { io { runCatching { service.warm(account) } } }
    }

    /** Fragt nur einmal nach der Erlaubnis für Benachrichtigungen. */
    fun shouldAskForNotifications(): Boolean = !store.askedNotifications.also { store.askedNotifications = true }

    /** Holt eine Mail zurück, die beim letzten Mal nicht fertig wurde. */
    private suspend fun restoreDraft() {
        val running = outbox.uploads.value.keys
        // Fehlgeschlagene kommen über das Ergebnis des Versands zurück, nicht doppelt von hier.
        val failed = outbox.outcomes.value.map { it.draft.id }.toSet()
        val found = io { files.loadDrafts(cleanUp = running.isEmpty()) }
        waiting += found.filter { account(it.accountId) != null && it.id !in running && it.id !in failed }
        openWaiting()
    }

    private fun openWaiting() {
        if (state.value.draft != null) return
        val next = waiting.removeFirstOrNull() ?: return
        _state.update {
            it.copy(
                screen = Screen.Compose(it.screen), draft = next, draftStart = null, askSaveDraft = false,
                notice = it.notice ?: Notice("Your unfinished mail is back"),
            )
        }
    }

    // --- Posteingang ---

    fun select(accountId: String?) {
        _state.update { it.copy(selected = accountId, sort = store.sortMode(accountId ?: UNIFIED), picked = emptySet()) }
        if (state.value.searching) search(state.value.query)
        loadStale()
    }

    fun show(category: Category) {
        // Ein Tipp auf die Leiste beendet die Suche.
        if (state.value.query.isNotEmpty()) search("")
        _state.update { if (it.category == category) it else it.copy(category = category, topic = null, kept = emptyMap(), picked = emptySet()) }
        loadStale()
    }

    /** Vom Widget aus: ungelesene Mails aller Konten. Eine Mail, die man gerade schreibt, bleibt offen. */
    fun openUnread() {
        if (state.value.accounts.isEmpty()) return
        _state.update {
            it.copy(
                screen = if (it.draft != null) it.screen else Screen.Inbox,
                selected = null, sort = store.sortMode(UNIFIED), category = Category.UNREAD, topic = null,
                kept = emptyMap(), picked = emptySet(), query = "", found = emptyList(), searchNote = null,
            )
        }
        loadStale()
    }

    private fun loadStale() {
        val now = System.currentTimeMillis()
        state.value.shownKeys.filter { now - (loadedAt[it] ?: 0) > FRESH_MS }.forEach { load(it) }
    }

    fun sortBy(mode: SortMode) {
        store.setSortMode(state.value.selected ?: UNIFIED, mode)
        _state.update { it.copy(sort = mode) }
    }

    // --- Kategorien der App ---

    fun filter(topic: String?) = _state.update { it.copy(topic = topic, picked = emptySet()) }

    fun setTopics(topics: TopicSettings) {
        store.topics = topics
        _state.update { s ->
            s.copy(topics = topics, topic = s.topic?.takeIf { id -> topics.on && topics.shown.any { it.id == id } })
        }
    }

    fun askAssign(mails: List<MailHeader>) = _state.update { it.copy(assign = mails) }

    fun cancelAssign() = _state.update { it.copy(assign = emptyList()) }

    /** [keys]: Adressen oder "@domain". Ohne [topic] entscheidet wieder die App. */
    fun assign(keys: List<String>, senders: List<String>, topic: String?) {
        val s = state.value
        // Ältere Zuordnungen einzelner Adressen gingen sonst einer neuen für die ganze Domain vor.
        val rules = s.topics.rules - senders.toSet() - keys.toSet() + if (topic == null) emptyMap() else keys.associateWith { topic }
        setTopics(s.topics.copy(rules = rules))
        val name = s.topics.all.firstOrNull { it.id == topic }?.name
        _state.update {
            it.copy(assign = emptyList(), picked = emptySet(), notice = Notice(if (name == null) "Sorted automatically again" else "Now in $name"))
        }
    }

    // --- Mailinglisten ---

    /** Meldet per Klick oder Mail ab. Links ohne diese Möglichkeit öffnet die Oberfläche selbst. */
    fun unsubscribe(mail: MailHeader) {
        val way = unsubscribeOf(mail.listInfo) ?: return
        val account = account(mail.accountId) ?: return
        val link = way.web
        if (way.oneClick && link != null) busy {
            io { Unsubscriber.oneClick(link) }
            _state.update { it.copy(notice = Notice("Unsubscribed from ${mail.person}")) }
        } else {
            val draft = way.mail?.let { unsubscribeDraft(account.id, it) }
            if (draft == null) tell("This sender offers no working way to unsubscribe")
            else outbox.submit(account, draft.copy(id = UUID.randomUUID().toString()), send = true, remember = false)
        }
    }

    fun setSwipes(right: SwipeAction, left: SwipeAction) {
        store.setSwipes(right, left)
        _state.update { it.copy(swipeRight = right, swipeLeft = left) }
    }

    fun refresh() = state.value.shownKeys.forEach { load(it) }

    fun loadMore() = state.value.shownKeys.forEach {
        limits[it] = (limits[it] ?: PAGE) + PAGE
        load(it)
    }

    private fun load(key: ListKey) {
        val account = account(key.accountId) ?: return
        if (key in state.value.loading) return
        _state.update { it.copy(loading = it.loading + key, errors = it.errors - key.accountId) }
        viewModelScope.launch {
            try {
                fetch(account, key, background = false)
                preload(account)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(errors = it.errors + (key.accountId to explain(e))) }
            } finally {
                _state.update { it.copy(loading = it.loading - key) }
            }
        }
    }

    private suspend fun fetch(account: Account, key: ListKey, background: Boolean) {
        val started = System.currentTimeMillis()
        val limit = limits[key] ?: PAGE
        val known = state.value.lists.filterKeys { it.accountId == key.accountId && it.category.box == key.category.box }
            .values.flatten()
        val loaded = io { service.headers(account, key.category, limit, known, if (background) Lane.BACKGROUND else Lane.LISTS) }
        val mails = readChanges.apply(loaded, started).filterNot { it.key in moved }
        _state.update { s ->
            // Konto könnte inzwischen entfernt worden sein.
            if (s.accounts.none { it.id == key.accountId }) s
            else s.copy(lists = mergeLoaded(s.lists, key, mails, complete = loaded.size < limit))
        }
        loadedAt[key] = System.currentTimeMillis()
        if (key.category == Category.UNREAD && loaded.size < limit) store.setHiddenUnread(key.accountId, 0)
        saveCache(key.accountId, key.category.box)
        loadPreviews(key.accountId)
    }

    /** Holt Vorschauen schon geladener Mails vom Handy. Fragt nie den Server. */
    private suspend fun loadPreviews(accountId: String) {
        val s = state.value
        val missing = s.lists.filterKeys { it.accountId == accountId }.values.flatten()
            .distinctBy { it.key }.filter { it.key !in s.previews }
        val found = io { missing.mapNotNull { m -> saved.preview(m)?.let { m.key to it } } }
        if (found.isNotEmpty()) _state.update { it.copy(previews = it.previews + found) }
    }

    /** Lädt im Hintergrund die neuesten Mails und einmal pro Start die übrigen Kategorien. */
    private fun preload(account: Account) {
        if (!preloading.add(account.id)) return
        viewModelScope.launch {
            try {
                // Eine einzelne kaputte Mail soll den Rest nicht aufhalten, ein fehlendes Netz schon.
                var failures = 0
                suspend fun attempt(block: suspend () -> Unit) {
                    if (failures >= 2 || state.value.accounts.none { it.id == account.id }) return
                    try {
                        block()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Nur Vorladen: beim Antippen wird neu geladen und ein Fehler angezeigt.
                        failures++
                    }
                }
                state.value.lists[ListKey(account.id, Category.INBOX)].orEmpty()
                    .sortedByDescending { it.dateMillis }.take(PRELOAD_MAILS)
                    .forEach { mail ->
                        attempt {
                            if (io { saved.has(mail) }) return@attempt
                            val preview = io {
                                service.body(account, mail, Lane.BACKGROUND).let { saved.put(mail, it); previewOf(it) }
                            }
                            _state.update { it.copy(previews = it.previews + (mail.key to preview)) }
                        }
                    }
                if (preloaded.add(account.id)) {
                    for (category in Category.entries) {
                        val key = ListKey(account.id, category)
                        if (key in loadedAt || key in state.value.loading) continue
                        attempt { fetch(account, key, background = true) }
                    }
                }
            } finally {
                preloading -= account.id
            }
            if (outbox.uploads.value.isEmpty()) io { service.close(account.id, Lane.BACKGROUND) }
        }
    }

    /** Speichert die geladenen Listen eines Kontos, wahlweise nur die eines Ordners. */
    private suspend fun saveCache(accountId: String, box: Box? = null) {
        val lists = state.value.lists.filterKeys { it.accountId == accountId && (box == null || it.category.box == box) }
        io {
            lists.forEach { (key, mails) -> store.cacheHeaders(key, mails) }
            if (box == null || box == Box.INBOX) UnreadWidget.draw(shared)
        }
    }

    // --- Lesen ---

    fun open(group: MailGroup) = open(startOf(group))

    fun open(mail: MailHeader) {
        val account = account(mail.accountId) ?: return
        _state.update { it.copy(screen = Screen.Read(mail), body = bodies[mail.key]) }
        action(onError = { if ((state.value.screen as? Screen.Read)?.mail?.key == mail.key) back() }) {
            val body = bodies[mail.key] ?: io {
                saved.get(mail) ?: service.body(account, mail).also { saved.put(mail, it) }
            }
            bodies[mail.key] = body
            _state.update { if ((it.screen as? Screen.Read)?.mail?.key == mail.key) it.copy(body = body) else it }
            if (mail.key !in state.value.previews) _state.update { it.copy(previews = it.previews + (mail.key to previewOf(body))) }
            preloadFiles(mail, body)
        }
        if (!mail.read) setRead(listOf(mail), true)
    }

    fun setPreloadFiles(on: Boolean) {
        store.preloadFiles = on
        _state.update { it.copy(preloadFiles = on) }
    }

    fun markUnread(mail: MailHeader) {
        back()
        setRead(listOf(mail), false)
    }

    fun swipe(group: MailGroup, effect: SwipeEffect) = when (effect) {
        is SwipeEffect.SetRead -> mark(listOf(group), effect.read)
        is SwipeEffect.Move -> move(group.mails, effect.to)
    }

    /** Als gelesen gilt die ganze Unterhaltung, als ungelesen nur ihre neueste Mail. */
    fun mark(groups: List<MailGroup>, read: Boolean) =
        setRead(if (read) groups.flatMap { it.mails } else groups.map { it.mails.last() }, read)

    // Jede Gruppe liegt in einem Ordner eines Kontos und braucht deshalb nur einen Befehl.
    private fun groups(mails: List<MailHeader>) = mails.groupBy { it.accountId to it.box }.values

    /** Ändert die Anzeige sofort und nimmt sie zurück, wenn der Server ablehnt. */
    fun setRead(mails: List<MailHeader>, read: Boolean) = groups(mails.filter { it.read != read || mails.size == 1 }).forEach { group ->
        val account = account(group.first().accountId) ?: return@forEach
        val keys = group.map { it.key }.toSet()
        fun showAs(value: Boolean) = _state.update { s ->
            s.copy(
                lists = s.lists.mapValues { (_, list) -> list.map { if (it.key in keys) it.copy(read = value) else it } },
                found = s.found.map { if (it.key in keys) it.copy(read = value) else it },
                kept = s.kept + group.filter { s.category == Category.UNREAD || it.key in s.kept }
                    .associate { it.key to it.copy(read = value) },
            )
        }
        showAs(read)
        keys.forEach { readChanges.begin(it, read) }
        action(onError = {
            keys.forEach { readChanges.failed(it) }
            showAs(!read)
        }) {
            io { service.setRead(account, group, read) }
            keys.forEach { readChanges.done(it, System.currentTimeMillis()) }
            if (!read) loadedAt.remove(ListKey(account.id, Category.UNREAD))
            saveCache(account.id)
        }
    }

    fun move(mails: List<MailHeader>, to: Box) {
        val open = (state.value.screen as? Screen.Read)?.mail?.key
        if (mails.any { it.key == open }) back()
        // Aktuellen Stand nehmen: beim Lesen wurde die Mail vielleicht gerade als gelesen markiert.
        val latest = (state.value.found + state.value.lists.values.flatten() + state.value.kept.values).associateBy { it.key }
        val groups = groups(mails.filter { it.box != to && it.key !in moved }.map { latest[it.key] ?: it })
        if (groups.isEmpty()) return
        val keys = groups.flatten().map { it.key }.toSet()
        moved += keys
        _state.update { s ->
            s.copy(
                lists = s.lists.mapValues { (_, list) -> list.filterNot { it.key in keys } },
                kept = s.kept - keys,
                picked = s.picked - keys,
                found = s.found.filterNot { it.key in keys },
            )
        }
        action {
            val results = mutableListOf<MailHeader>()
            var done = 0
            var problem: String? = null
            for (group in groups) {
                try {
                    val account = account(group.first().accountId) ?: error("This account no longer exists")
                    results += io { service.move(account, group, to) }
                    done += group.size
                    expire(account.id, to)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    moved -= group.map { it.key }.toSet()
                    group.forEach(::insert)
                    problem = explain(e)
                }
            }
            results.forEach(::insert)
            val from = groups.first().first().box
            val text = problem ?: if (done == 1) "Moved to ${to.label}" else "Moved $done mails to ${to.label}"
            _state.update { it.copy(notice = Notice(text, if (results.isEmpty()) null else Undo(results, from))) }
            groups.map { it.first().accountId }.distinct().forEach { saveCache(it) }
        }
    }

    fun undo(undo: Undo) = action {
        val keys = undo.mails.map { it.key }.toSet()
        for (group in groups(undo.mails)) {
            val account = account(group.first().accountId) ?: continue
            val restored = io { service.move(account, group, undo.to) }
            moved += group.map { it.key }
            expire(account.id, undo.to)
            restored.forEach(::insert)
        }
        _state.update { s -> s.copy(lists = s.lists.mapValues { (_, list) -> list.filterNot { it.key in keys } }) }
        refresh()
    }

    // --- Auswahl, Suche und Aussehen ---

    fun pick(group: MailGroup) = _state.update {
        val key = group.head.key
        it.copy(picked = if (key in it.picked) it.picked - key else it.picked + key)
    }

    fun pickAll() = _state.update { s ->
        val all = s.rows.map { it.head.key }.toSet()
        s.copy(picked = if (s.picked.containsAll(all)) emptySet() else all)
    }

    /** Auswahl durch Ziehen über mehrere Mails. */
    fun setPicked(keys: Set<String>) = _state.update { it.copy(picked = keys) }

    fun clearPicked() = _state.update { it.copy(picked = emptySet()) }

    /** Zeigt sofort Treffer vom Handy und fragt kurz nach dem letzten Tastendruck die Server. */
    fun search(query: String) {
        searchJob?.cancel()
        _state.update {
            it.copy(query = query, picked = emptySet(), found = emptyList(), searchRunning = false, searchNote = null)
        }
        if (query.trim().length < 2) return
        searchJob = viewModelScope.launch {
            delay(600)
            _state.update { it.copy(searchRunning = true) }
            val s = state.value
            val accounts = s.accounts.filter { s.selected == null || it.id == s.selected }
            coroutineScope { accounts.map { async { searchServer(it, s.searchBoxes, query) } }.awaitAll() }
            _state.update { it.copy(searchRunning = false) }
        }
    }

    /** Erst Absender und Betreff, das geht schnell. Dann der Text, das kann beim Anbieter dauern. */
    private suspend fun searchServer(account: Account, boxes: List<Box>, query: String) {
        for (inText in listOf(false, true)) {
            try {
                val hits = io { service.search(account, boxes, query, inText) }.filterNot { it.key in moved }
                _state.update { s ->
                    if (s.query != query) s else s.copy(found = (hits + s.found).distinctBy { it.key })
                }
                val previews = io { hits.mapNotNull { m -> saved.preview(m)?.let { m.key to it } } }
                _state.update { it.copy(previews = it.previews + previews) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val what = if (inText) "Text inside mails could not be searched" else "Search failed"
                _state.update { if (it.query == query) it.copy(searchNote = "${account.email}: $what. ${explain(e)}") else it }
                return
            }
        }
    }

    fun setLook(look: Look) {
        store.theme = look.theme
        store.black = look.black
        store.compact = look.compact
        store.conversations = look.conversations
        val recolor = store.accents != look.accents
        store.accents = look.accents
        _state.update { it.copy(look = look) }
        if (recolor) viewModelScope.launch { io { UnreadWidget.draw(shared) } }
    }

    /** Dieser Ordner hat sich geändert und wird beim nächsten Öffnen neu geladen. */
    private fun expire(accountId: String, box: Box) {
        loadedAt.keys.removeAll { it.accountId == accountId && it.category.box == box }
    }

    /** Setzt eine Mail in alle bereits geladenen Listen, in die sie gehört. */
    private fun insert(mail: MailHeader) = _state.update { s ->
        s.copy(
            lists = s.lists.mapValues { (key, list) ->
                val belongs = key.accountId == mail.accountId && key.category.box == mail.box &&
                    (key.category != Category.UNREAD || !mail.read)
                if (belongs && list.none { it.key == mail.key }) list + mail else list
            },
            kept = if (s.category == Category.UNREAD && mail.box == Box.INBOX) s.kept + (mail.key to mail) else s.kept,
            found = if (s.searching && mail.box in s.searchBoxes) s.found + mail else s.found,
        )
    }

    // --- Schreiben ---

    /** Vom Widget aus. Eine angefangene Mail bleibt offen. */
    fun composeFromWidget() {
        if (state.value.draft == null) compose()
    }

    fun compose() {
        val s = state.value
        startDraft(Draft(s.selected ?: s.accounts.firstOrNull()?.id ?: return))
    }

    /** Aus einer anderen App. Eine angefangene Mail geht nicht verloren, sie kommt danach zurück. */
    fun composeShared(to: String, subject: String, text: String, uris: List<Uri>, cc: String = "") {
        val s = state.value
        val account = s.selected ?: s.accounts.firstOrNull()?.id
        if (account == null) {
            _state.update { it.copy(notice = Notice("Add an account first")) }
            return
        }
        action {
            // Vorher räumt der Start noch alte Anhänge weg und würde die neuen mitnehmen.
            restored.await()
            val added = io { uris.map(files::import) }
            state.value.draft?.let {
                waiting.addFirst(it)
                closeQuietly()
            }
            startDraft(Draft(account, to = to, cc = cc, subject = subject, text = text, files = added))
            edit { it }
        }
    }

    private fun closeQuietly() = _state.update { it.copy(screen = (it.screen as? Screen.Compose)?.from ?: it.screen, draft = null, draftStart = null, askSaveDraft = false) }

    fun reply(mail: MailHeader, body: MailBody, all: Boolean) {
        val account = account(mail.accountId) ?: return
        startDraft(replyDraft(mail, body, setOf(account.email, account.smtpUser), all))
    }

    fun forward(mail: MailHeader, body: MailBody) {
        val date = Instant.ofEpochMilli(mail.dateMillis).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm", Locale.ENGLISH))
        startDraft(forwardDraft(mail, body, date, fetchLater(mail, body)))
    }

    fun continueWriting(mail: MailHeader, body: MailBody) = startDraft(continueDraft(mail, body, fetchLater(mail, body)))

    /** Beginnt mit dem Laden der Anhänge, wartet aber nicht darauf. Das übernimmt der Versand. */
    private fun fetchLater(mail: MailHeader, body: MailBody): List<DraftFile> {
        account(mail.accountId)?.let { account ->
            body.attachments.forEach { downloads.get(account, mail, it.index, it.name) }
        }
        return filesFrom(mail, body)
    }

    private fun startDraft(new: Draft) {
        val draft = new.copy(id = UUID.randomUUID().toString())
        _state.update {
            it.copy(screen = Screen.Compose(it.screen), draft = draft, draftStart = draft, askSaveDraft = false)
        }
    }

    fun edit(change: (Draft) -> Draft) {
        _state.update { s -> s.copy(draft = s.draft?.let(change)) }
        autosave?.cancel()
        autosave = viewModelScope.launch {
            delay(400)
            state.value.draft?.let { d -> io { files.saveDraft(d) } }
        }
    }

    fun attach(uris: List<Uri>) {
        if (uris.isEmpty()) return
        busy {
            val added = io { uris.map(files::import) }
            edit { it.copy(files = it.files + added) }
            if (state.value.draft?.files.orEmpty().sumOf { it.size } > 18_000_000) {
                _state.update { it.copy(notice = Notice("These attachments are large. Many providers reject mails over 20 to 25 MB.")) }
            }
        }
    }

    fun detach(file: DraftFile) {
        edit { it.copy(files = it.files - file) }
        action { io { files.remove(file) } }
    }

    fun send() {
        val draft = tidyRecipients(state.value.draft ?: return)
        val account = account(draft.accountId) ?: return
        if (draft.to.isBlank() && draft.cc.isBlank() && draft.bcc.isBlank()) {
            _state.update { it.copy(notice = Notice("Please enter a recipient")) }
            return
        }
        try {
            MailFormat.checkRecipients(draft)
        } catch (e: AddressException) {
            _state.update { it.copy(notice = Notice(explain(e))) }
            return
        }
        upload(account, draft, send = true)
    }

    /** Bedenkzeit genutzt: die Mail öffnet sich wieder zum Bearbeiten. */
    fun recall(draft: Draft) {
        if (!outbox.recall(draft.id)) {
            _state.update { it.copy(notice = Notice("Too late, this mail is already on its way")) }
            return
        }
        draft.replaces?.let { moved -= it.key }
        expire(draft.accountId, Box.DRAFTS)
        if (state.value.category.box == Box.DRAFTS) refresh()
        waiting.addFirst(draft)
        _state.update { it.copy(notice = Notice("Not sent")) }
        openWaiting()
    }

    /** Adressen für Vorschläge, aus bisherigen Empfängern und den geladenen Mails. Fragt nie die Kontakte des Handys. */
    fun contacts(): List<Contact> = state.value.let { s ->
        contactsFrom(s.lists.values.flatten(), store.recipients(), s.accounts.map { it.email }.toSet())
    }

    fun setSignature(account: Account, text: String) {
        store.setSignature(account.id, text.trim())
        _state.update { it.copy(signatures = it.signatures + (account.id to text.trim())) }
    }

    fun setUndoSeconds(seconds: Int) {
        store.undoSeconds = seconds
        _state.update { it.copy(undoSeconds = seconds) }
    }

    fun keepWriting() = _state.update { it.copy(askSaveDraft = false) }

    fun saveDraft() {
        val draft = state.value.draft ?: return
        val account = account(draft.accountId) ?: return
        upload(account, draft, send = false)
    }

    /** Die zuletzt geschlossene Mail wurde abgeschickt. Dann zeigt der Posteingang noch kurz "Undo". */
    var sent = false
        private set

    fun discardDraft() {
        sent = false
        val draft = state.value.draft ?: return
        closeCompose(draft)
        action {
            autosave?.cancelAndJoin()
            io {
                files.forgetDraft(draft)
                files.removeFiles(draft)
            }
        }
    }

    private fun closeCompose(draft: Draft) {
        _state.update {
            val from = (it.screen as? Screen.Compose)?.from ?: it.screen
            // Ein ersetzter Entwurf verschwindet gleich, also nicht zu ihm zurückkehren.
            val gone = (from as? Screen.Read)?.mail?.key == draft.replaces?.key
            it.copy(
                screen = if (gone) Screen.Inbox else from, draft = null, draftStart = null, askSaveDraft = false,
            )
        }
        openWaiting()
    }

    /** Schließt das Schreibfenster sofort. Alles Weitere läuft im Hintergrund, auch wenn man die App verlässt. */
    private fun upload(account: Account, draft: Draft, send: Boolean) {
        if (state.value.busy) return
        sent = send
        val pendingSave = autosave
        draft.replaces?.let { old ->
            moved += old.key
            _state.update { s -> s.copy(lists = s.lists.mapValues { (_, list) -> list.filterNot { it.key == old.key } }) }
        }
        closeCompose(draft)
        // Eine noch laufende Sicherung darf die des Versands nicht überschreiben.
        viewModelScope.launch(NonCancellable) {
            pendingSave?.cancelAndJoin()
            val hold = if (send) state.value.undoSeconds * 1000L else 0
            outbox.submit(account, draft, send, hold)
            if (hold > 0) _state.update { it.copy(notice = Notice("Sending…", recall = draft, recallMs = hold)) }
        }
    }

    /** Verarbeitet das Ergebnis eines Versands. Ging er schief, öffnet sich die Mail wieder. */
    private fun finish(outcome: Outcome) {
        outbox.seen(outcome)
        val draft = outcome.draft
        if (outcome.error && account(draft.accountId) != null) {
            draft.replaces?.let { moved -= it.key }
            waiting.addFirst(draft)
            openWaiting()
        }
        _state.update { it.copy(notice = Notice(outcome.message)) }
        listOf(Box.SENT, Box.DRAFTS, Box.TRASH).forEach { expire(draft.accountId, it) }
        if (state.value.category.box == Box.DRAFTS || state.value.category.box == Box.SENT) refresh()
    }

    // --- Anhänge ---

    /** Bilder zeigt die App selbst. Alles andere übernimmt die App, die der Nutzer dafür eingestellt hat. */
    fun openAttachment(mail: MailHeader, attachment: Attachment, all: List<Attachment>) {
        if (!isImage(attachment)) return openExternally(mail, attachment)
        val images = all.filter(::isImage)
        val start = images.indexOf(attachment)
        if (start < 0) return openExternally(mail, attachment)
        _state.update { it.copy(screen = Screen.Images(mail, images, start, it.screen)) }
    }

    fun openExternally(mail: MailHeader, attachment: Attachment) = busy {
        val file = fetchAttachment(mail, attachment)
        val app = getApplication<Application>()
        val guessed = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
        val type = if (attachment.mimeType == "application/octet-stream") guessed ?: attachment.mimeType else attachment.mimeType
        val uri = FileProvider.getUriForFile(app, "com.xaytag.mail.files", file)
        try {
            app.startActivity(
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        } catch (e: ActivityNotFoundException) {
            _state.update { it.copy(notice = Notice("No app on this phone can open this file. You can still save it.")) }
        }
    }

    fun saveAttachment(mail: MailHeader, attachment: Attachment, target: Uri) = busy {
        val file = fetchAttachment(mail, attachment)
        io { files.export(file, target) }
        _state.update { it.copy(notice = Notice("Saved ${attachment.name}")) }
    }

    suspend fun fetchAttachment(mail: MailHeader, attachment: Attachment): File {
        val account = account(mail.accountId) ?: error("This account no longer exists")
        return downloads.get(account, mail, attachment.index, attachment.name).await()
    }

    private fun preloadFiles(mail: MailHeader, body: MailBody) {
        if (!state.value.preloadFiles) return
        val account = account(mail.accountId) ?: return
        var total = 0L
        for (attachment in body.attachments) {
            total += maxOf(attachment.size, 0)
            if (total > PRELOAD_LIMIT) break
            downloads.get(account, mail, attachment.index, attachment.name)
        }
    }

    private fun busy(block: suspend () -> Unit) {
        if (state.value.busy) return
        _state.update { it.copy(busy = true) }
        action(always = { _state.update { it.copy(busy = false) } }, block = block)
    }

    // --- Konten ---

    /** [account] hat in imapUser und smtpUser den eingegebenen Benutzernamen, [password] ist bei Microsoft leer. */
    fun addAccount(account: Account, password: String) {
        if (state.value.busy) return
        if (state.value.accounts.any { it.email.equals(account.email, ignoreCase = true) }) {
            _state.update { it.copy(notice = Notice("This account is already set up")) }
            return
        }
        _state.update { it.copy(busy = true) }
        setupJob = action(always = { _state.update { it.copy(busy = false, deviceCode = null) } }) {
            val credential: String
            val secret: String
            if (account.provider.auth == Auth.MICROSOFT) {
                val code = io { MicrosoftAuth.start(account.clientId) }
                _state.update { it.copy(deviceCode = code) }
                val tokens = io { MicrosoftAuth.await(account.clientId, code) }
                credential = tokens.access
                secret = tokens.refresh ?: error("Microsoft did not return a permanent token")
            } else {
                credential = cleanPassword(account.provider, password)
                secret = credential
            }
            val working = io { service.verifyImap(account, credential) }
            val smtpProblem = io { runCatching { service.verifySmtp(working, credential) }.exceptionOrNull() }
            io {
                store.setSecret(working.id, secret)
                store.save(store.accounts() + working)
            }
            _state.update {
                it.copy(
                    accounts = it.accounts + working,
                    screen = Screen.Inbox,
                    selected = null,
                    sort = store.sortMode(UNIFIED),
                    category = Category.INBOX,
                    kept = emptyMap(),
                    notice = Notice(
                        smtpProblem?.let { e -> "Receiving works, sending does not yet: ${explain(e)}" }
                            ?: "${working.email} is set up",
                    ),
                )
            }
            load(ListKey(working.id, Category.INBOX))
        }
    }

    /** Nötig, weil Apple bei jeder Änderung des Hauptpassworts alle App-Passwörter widerruft. */
    fun changePassword(account: Account, password: String) {
        if (state.value.busy) return
        _state.update { it.copy(busy = true) }
        action(always = { _state.update { it.copy(busy = false) } }) {
            val secret = cleanPassword(account.provider, password)
            io {
                service.verifyImap(account, secret)
                store.setSecret(account.id, secret)
                service.forget(account.id)
            }
            _state.update { it.copy(notice = Notice("Password saved")) }
            load(ListKey(account.id, Category.INBOX))
        }
    }

    fun removeAccount(account: Account) {
        _state.update {
            it.copy(
                accounts = it.accounts - account,
                lists = it.lists.filterKeys { key -> key.accountId != account.id },
                kept = it.kept.filterValues { mail -> mail.accountId != account.id },
                errors = it.errors - account.id,
                selected = null,
                sort = store.sortMode(UNIFIED),
            )
        }
        action {
            io {
                files.loadDrafts().filter { it.accountId == account.id }.forEach {
                    files.forgetDraft(it)
                    files.removeFiles(it)
                }
                store.delete(account.id)
                saved.clear(account.id)
                service.forget(account.id)
                UnreadWidget.draw(shared)
            }
        }
    }

    // --- Navigation ---

    fun show(screen: Screen) = _state.update { it.copy(screen = screen) }

    fun back() {
        if (state.value.screen == Screen.Inbox && state.value.picked.isEmpty()) searchJob?.cancel()
        state.value.let { s ->
            // Nichts geändert: ohne Nachfrage schließen, aber Kopien und Sicherung trotzdem wegräumen.
            if (s.screen is Screen.Compose && !s.busy && s.draft != null && s.draft == s.draftStart) return discardDraft()
        }
        if (state.value.screen == Screen.AddAccount) setupJob?.cancel()
        _state.update {
            when (val s = it.screen) {
                is Screen.Compose -> when {
                    it.busy -> it
                    it.draft != null && it.draft != it.draftStart -> it.copy(askSaveDraft = true)
                    else -> it.copy(screen = s.from, draft = null)
                }
                is Screen.Images -> it.copy(screen = s.from)
                Screen.Topics -> it.copy(screen = Screen.Accounts)
                Screen.AddAccount -> it.copy(screen = if (it.accounts.isEmpty()) Screen.AddAccount else Screen.Accounts)
                // Im Posteingang führt "Zurück" erst zur normalen Ansicht.
                Screen.Inbox -> when {
                    it.picked.isNotEmpty() -> it.copy(picked = emptySet())
                    it.query.isNotEmpty() -> it.copy(query = "", found = emptyList(), searchRunning = false, searchNote = null)
                    it.topic != null -> it.copy(topic = null)
                    else -> it.copy(category = Category.INBOX, kept = emptyMap())
                }
                else -> it.copy(screen = Screen.Inbox, body = null)
            }
        }
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    // --- Hilfen ---

    private fun account(id: String) = state.value.accounts.firstOrNull { it.id == id }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun action(onError: () -> Unit = {}, always: () -> Unit = {}, block: suspend () -> Unit): Job =
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onError()
                _state.update { it.copy(notice = Notice(explain(e))) }
            } finally {
                always()
            }
        }
}
