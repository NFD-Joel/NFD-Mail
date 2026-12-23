package com.xaytag.mail.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Auth
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.Attachment
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.DraftFile
import com.xaytag.mail.core.ListKey
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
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
import com.xaytag.mail.data.MicrosoftAuth
import com.xaytag.mail.data.Outcome
import com.xaytag.mail.data.explain
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import javax.mail.internet.AddressException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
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
    data class Read(val mail: MailHeader) : Screen
    data class Compose(val from: Screen) : Screen
    data class Images(val mail: MailHeader, val images: List<Attachment>, val start: Int, val from: Screen) : Screen
}

data class Undo(val mail: MailHeader, val to: Box)

data class Notice(val text: String, val undo: Undo? = null)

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
) {
    val shownKeys: List<ListKey>
        get() = accounts.filter { selected == null || it.id == selected }.map { ListKey(it.id, category) }

    val visibleMails: List<MailHeader>
        get() = shownKeys.flatMap { mailsFor(lists, it, kept.values) }

    fun unread(accountId: String): Int = lists[ListKey(accountId, Category.INBOX)].orEmpty().count { !it.read }
}

private const val UNIFIED = "alle"
private const val PAGE = 50

/** So viele der neuesten Mails werden vorab geladen, damit sie sich sofort öffnen. */
private const val PRELOAD_MAILS = 15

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
    private var autosave: Job? = null

    /** Unfertige Mails, die sich öffnen, sobald das Schreibfenster frei ist. */
    private val waiting = ArrayDeque<Draft>()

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
            restoreDraft()
            refresh()
            warm()
            launch { outbox.uploads.collect { running -> _state.update { it.copy(uploads = running) } } }
            outbox.outcomes.collect { list -> list.forEach(::finish) }
        }
    }

    /** Beim Zurückkehren in die App: Listen auffrischen und Verbindungen aufbauen, bevor man etwas antippt. */
    fun wake() {
        val now = System.currentTimeMillis()
        if (now - awakeAt < 60_000) return
        awakeAt = now
        refresh()
        warm()
    }

    fun asleep() { awakeAt = System.currentTimeMillis() }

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
        _state.update { it.copy(selected = accountId, sort = store.sortMode(accountId ?: UNIFIED)) }
        loadStale()
    }

    fun show(category: Category) {
        _state.update { if (it.category == category) it else it.copy(category = category, kept = emptyMap()) }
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
        saveCache(key.accountId, key.category.box)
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
                        attempt { io { if (!saved.has(mail)) saved.put(mail, service.body(account, mail, Lane.BACKGROUND)) } }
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
        io { lists.forEach { (key, mails) -> store.cacheHeaders(key, mails) } }
    }

    // --- Lesen ---

    fun open(mail: MailHeader) {
        val account = account(mail.accountId) ?: return
        _state.update { it.copy(screen = Screen.Read(mail), body = bodies[mail.key]) }
        action(onError = { if ((state.value.screen as? Screen.Read)?.mail?.key == mail.key) back() }) {
            val body = bodies[mail.key] ?: io {
                saved.get(mail) ?: service.body(account, mail).also { saved.put(mail, it) }
            }
            bodies[mail.key] = body
            _state.update { if ((it.screen as? Screen.Read)?.mail?.key == mail.key) it.copy(body = body) else it }
            preloadFiles(mail, body)
        }
        if (!mail.read) setRead(mail, true)
    }

    fun setPreloadFiles(on: Boolean) {
        store.preloadFiles = on
        _state.update { it.copy(preloadFiles = on) }
    }

    fun markUnread(mail: MailHeader) {
        back()
        setRead(mail, false)
    }

    fun swipe(mail: MailHeader, effect: SwipeEffect) = when (effect) {
        is SwipeEffect.SetRead -> setRead(mail, effect.read)
        is SwipeEffect.Move -> move(mail, effect.to)
    }

    /** Ändert die Anzeige sofort und nimmt sie zurück, wenn der Server ablehnt. */
    private fun setRead(mail: MailHeader, read: Boolean) {
        val account = account(mail.accountId) ?: return
        fun showAs(value: Boolean) = _state.update { s ->
            s.copy(
                lists = s.lists.mapValues { (_, list) ->
                    list.map { if (it.key == mail.key) it.copy(read = value) else it }
                },
                kept = if (s.category == Category.UNREAD || mail.key in s.kept) {
                    s.kept + (mail.key to mail.copy(read = value))
                } else s.kept,
            )
        }
        showAs(read)
        readChanges.begin(mail.key, read)
        action(onError = {
            readChanges.failed(mail.key)
            showAs(!read)
        }) {
            io { service.setRead(account, mail, read) }
            readChanges.done(mail.key, System.currentTimeMillis())
            if (!read) loadedAt.remove(ListKey(account.id, Category.UNREAD))
            saveCache(account.id)
        }
    }

    fun move(mail: MailHeader, to: Box) {
        val account = account(mail.accountId) ?: return
        if (mail.box == to || mail.key in moved) return
        if ((state.value.screen as? Screen.Read)?.mail?.key == mail.key) back()
        // Aktuellen Stand nehmen: beim Lesen wurde die Mail vielleicht gerade als gelesen markiert.
        val current = (state.value.kept.values + state.value.lists.values.flatten()).firstOrNull { it.key == mail.key } ?: mail
        moved += mail.key
        _state.update { s ->
            s.copy(
                lists = s.lists.mapValues { (_, list) -> list.filterNot { it.key == mail.key } },
                kept = s.kept - mail.key,
            )
        }
        action(onError = {
            moved -= mail.key
            insert(current)
        }) {
            val result = io { service.move(account, current, to) }
            expire(account.id, to)
            result?.let(::insert)
            _state.update { it.copy(notice = Notice("Moved to ${to.label}", result?.let { m -> Undo(m, mail.box) })) }
            saveCache(account.id)
        }
    }

    fun undo(undo: Undo) {
        val account = account(undo.mail.accountId) ?: return
        action {
            val restored = io { service.move(account, undo.mail, undo.to) }
            moved += undo.mail.key
            _state.update { s ->
                s.copy(lists = s.lists.mapValues { (_, list) -> list.filterNot { it.key == undo.mail.key } })
            }
            expire(account.id, undo.to)
            if (restored != null) insert(restored) else refresh()
            saveCache(account.id)
        }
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
        )
    }

    // --- Schreiben ---

    fun compose() {
        val s = state.value
        startDraft(Draft(s.selected ?: s.accounts.firstOrNull()?.id ?: return))
    }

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
        val draft = state.value.draft ?: return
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

    fun keepWriting() = _state.update { it.copy(askSaveDraft = false) }

    fun saveDraft() {
        val draft = state.value.draft ?: return
        val account = account(draft.accountId) ?: return
        upload(account, draft, send = false)
    }

    fun discardDraft() {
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
        val pendingSave = autosave
        draft.replaces?.let { old ->
            moved += old.key
            _state.update { s -> s.copy(lists = s.lists.mapValues { (_, list) -> list.filterNot { it.key == old.key } }) }
        }
        closeCompose(draft)
        // Eine noch laufende Sicherung darf die des Versands nicht überschreiben.
        viewModelScope.launch(NonCancellable) {
            pendingSave?.cancelAndJoin()
            outbox.submit(account, draft, send)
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
    fun openAttachment(mail: MailHeader, attachment: Attachment) {
        if (!isImage(attachment)) return openExternally(mail, attachment)
        val images = state.value.body?.attachments.orEmpty().filter(::isImage)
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
            }
        }
    }

    // --- Navigation ---

    fun show(screen: Screen) = _state.update { it.copy(screen = screen) }

    fun back() {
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
                Screen.AddAccount -> it.copy(screen = if (it.accounts.isEmpty()) Screen.AddAccount else Screen.Accounts)
                // Im Posteingang führt "Zurück" erst zur normalen Ansicht.
                Screen.Inbox -> it.copy(category = Category.INBOX, kept = emptyMap())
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
