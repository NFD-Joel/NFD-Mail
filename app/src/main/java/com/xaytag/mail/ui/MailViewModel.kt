package com.xaytag.mail.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Auth
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.ListKey
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.ReadChanges
import com.xaytag.mail.core.SortMode
import com.xaytag.mail.core.SwipeAction
import com.xaytag.mail.core.SwipeEffect
import com.xaytag.mail.core.cleanPassword
import com.xaytag.mail.core.htmlToText
import com.xaytag.mail.core.mailsFor
import com.xaytag.mail.core.mergeLoaded
import com.xaytag.mail.core.quote
import com.xaytag.mail.core.replySubject
import com.xaytag.mail.data.AccountStore
import com.xaytag.mail.data.DeviceCode
import com.xaytag.mail.data.MailService
import com.xaytag.mail.data.MicrosoftAuth
import javax.mail.AuthenticationFailedException
import javax.mail.internet.AddressException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val busy: Boolean = false,
    val deviceCode: DeviceCode? = null,
    val notice: Notice? = null,
) {
    val shownKeys: List<ListKey>
        get() = accounts.filter { selected == null || it.id == selected }.map { ListKey(it.id, category) }

    val visibleMails: List<MailHeader>
        get() = shownKeys.flatMap { mailsFor(lists, it, kept.values) }

    fun unread(accountId: String): Int = lists[ListKey(accountId, Category.INBOX)].orEmpty().count { !it.read }
}

private const val UNIFIED = "alle"
private const val PAGE = 50

/** So lange gilt eine Kategorie beim Wechseln als aktuell. Herunterziehen lädt immer neu. */
private const val FRESH_MS = 30_000L

class MailViewModel(app: Application) : AndroidViewModel(app) {
    private val store = AccountStore(app)
    private val service = MailService(store)
    private val limits = mutableMapOf<ListKey, Int>()

    /** Gerade verschobene Mails. Eine parallel laufende Aktualisierung soll sie nicht zurückbringen. */
    private val moved = mutableSetOf<String>()
    private val readChanges = ReadChanges()
    private val loadedAt = mutableMapOf<ListKey, Long>()
    private val preloaded = mutableSetOf<String>()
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
            refresh()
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
        val loaded = io { service.headers(account, key.category, limit, known, background) }
        val mails = readChanges.apply(loaded, started).filterNot { it.key in moved }
        _state.update { s ->
            // Konto könnte inzwischen entfernt worden sein.
            if (s.accounts.none { it.id == key.accountId }) s
            else s.copy(lists = mergeLoaded(s.lists, key, mails, complete = loaded.size < limit))
        }
        loadedAt[key] = System.currentTimeMillis()
        saveCache(key.accountId, key.category.box)
    }

    /** Lädt einmal pro Start die übrigen Kategorien im Hintergrund, eine nach der anderen. */
    private fun preload(account: Account) {
        if (!preloaded.add(account.id)) return
        viewModelScope.launch {
            for (category in Category.entries) {
                val key = ListKey(account.id, category)
                if (key in loadedAt || key in state.value.loading) continue
                if (state.value.accounts.none { it.id == account.id }) return@launch
                try {
                    fetch(account, key, background = true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Nur Vorladen: beim Antippen wird neu geladen und ein Fehler angezeigt.
                }
            }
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
        _state.update { it.copy(screen = Screen.Read(mail), body = null) }
        action(onError = { if ((state.value.screen as? Screen.Read)?.mail?.key == mail.key) back() }) {
            val body = io { service.body(account, mail) }
            _state.update { if ((it.screen as? Screen.Read)?.mail?.key == mail.key) it.copy(body = body) else it }
        }
        if (!mail.read) setRead(mail, true)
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

    fun compose() = _state.update { s ->
        val sender = s.selected ?: s.accounts.firstOrNull()?.id ?: return@update s
        s.copy(screen = Screen.Compose(s.screen), draft = Draft(sender))
    }

    fun reply(mail: MailHeader, body: MailBody) = _state.update { s ->
        val original = body.text ?: body.html?.let(::htmlToText).orEmpty()
        s.copy(
            screen = Screen.Compose(s.screen),
            draft = Draft(
                accountId = mail.accountId,
                to = body.replyTo,
                subject = replySubject(mail.subject),
                text = quote(original, mail.fromName.ifBlank { mail.fromAddress }),
                inReplyTo = body.messageId,
                references = body.references,
            ),
        )
    }

    fun edit(draft: Draft) = _state.update { it.copy(draft = draft) }

    fun send() {
        val draft = state.value.draft ?: return
        val account = account(draft.accountId) ?: return
        if (state.value.busy) return
        if (draft.to.isBlank()) {
            _state.update { it.copy(notice = Notice("Please enter a recipient")) }
            return
        }
        _state.update { it.copy(busy = true) }
        action(always = { _state.update { it.copy(busy = false) } }) {
            val warning = io { service.send(account, draft) }
            expire(account.id, Box.SENT)
            _state.update {
                it.copy(
                    screen = (it.screen as? Screen.Compose)?.from ?: it.screen,
                    draft = null,
                    notice = Notice(warning ?: "Sent"),
                )
            }
        }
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
                store.delete(account.id)
                service.forget(account.id)
            }
        }
    }

    // --- Navigation ---

    fun show(screen: Screen) = _state.update { it.copy(screen = screen) }

    fun back() {
        if (state.value.screen == Screen.AddAccount) setupJob?.cancel()
        _state.update {
            when (val s = it.screen) {
                is Screen.Compose -> it.copy(screen = s.from, draft = null)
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

    private fun explain(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.take(6).toList()
        return when {
            chain.any { it is AuthenticationFailedException } ->
                "Sign-in rejected. Check the address and app password. If you changed your main password, you need " +
                    "a new app password (Settings > tap the account). (${e.message.orEmpty().trim()})"
            chain.any { it is AddressException } -> "One of the recipient addresses is not valid"
            chain.any { it is java.security.GeneralSecurityException && it !is java.security.cert.CertificateException } &&
                chain.none { it is javax.net.ssl.SSLException } ->
                "The saved password can no longer be read. Please enter it again (Settings > tap the account)."
            // GrapheneOS meldet ein entzogenes Netzwerkrecht wie ein ausgefallenes Netz, nicht als Rechtefehler.
            chain.any { it is java.net.UnknownHostException || it is java.net.SocketException } ->
                "No connection to the server. Check your internet, and check in App info > Permissions that " +
                    "Network is allowed."
            chain.any { it is java.net.SocketTimeoutException } -> "The server is not responding"
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}
