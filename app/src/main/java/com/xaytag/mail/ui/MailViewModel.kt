package com.xaytag.mail.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Auth
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.SortMode
import com.xaytag.mail.core.cleanPassword
import com.xaytag.mail.core.htmlToText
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

data class UiState(
    val accounts: List<Account> = emptyList(),
    val mails: Map<String, List<MailHeader>> = emptyMap(),
    /** null = gemeinsamer Posteingang */
    val selected: String? = null,
    val sort: SortMode = SortMode.DATE,
    val loading: Set<String> = emptySet(),
    val errors: Map<String, String> = emptyMap(),
    val screen: Screen = Screen.Inbox,
    val body: MailBody? = null,
    val draft: Draft? = null,
    val busy: Boolean = false,
    val deviceCode: DeviceCode? = null,
    val message: String? = null,
) {
    val visibleMails: List<MailHeader>
        get() = if (selected == null) mails.values.flatten() else mails[selected].orEmpty()
}

private const val UNIFIED = "alle"
private const val PAGE = 50

class MailViewModel(app: Application) : AndroidViewModel(app) {
    private val store = AccountStore(app)
    private val service = MailService(store)
    private val limits = mutableMapOf<String, Int>()
    private var setupJob: Job? = null

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        val accounts = store.accounts()
        _state.value = UiState(
            accounts = accounts,
            mails = accounts.associate { it.id to store.cachedHeaders(it.id) },
            sort = store.sortMode(UNIFIED),
            screen = if (accounts.isEmpty()) Screen.AddAccount else Screen.Inbox,
        )
        refresh()
    }

    // --- Posteingang ---

    fun select(accountId: String?) =
        _state.update { it.copy(selected = accountId, sort = store.sortMode(accountId ?: UNIFIED)) }

    fun sortBy(mode: SortMode) {
        store.setSortMode(state.value.selected ?: UNIFIED, mode)
        _state.update { it.copy(sort = mode) }
    }

    fun refresh() = shownAccounts().forEach(::load)

    fun loadMore() = shownAccounts().forEach {
        limits[it.id] = (limits[it.id] ?: PAGE) + PAGE
        load(it)
    }

    private fun shownAccounts() = state.value.let { s -> s.accounts.filter { s.selected == null || it.id == s.selected } }

    private fun load(account: Account) {
        if (account.id in state.value.loading) return
        _state.update { it.copy(loading = it.loading + account.id, errors = it.errors - account.id) }
        viewModelScope.launch {
            try {
                val mails = io { service.headers(account, limits[account.id] ?: PAGE) }
                putMails(account.id) { mails }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(errors = it.errors + (account.id to explain(e))) }
            } finally {
                _state.update { it.copy(loading = it.loading - account.id) }
            }
        }
    }

    private suspend fun putMails(accountId: String, change: (List<MailHeader>) -> List<MailHeader>) {
        _state.update { s ->
            // Konto könnte inzwischen entfernt worden sein.
            if (s.accounts.none { it.id == accountId }) s
            else s.copy(mails = s.mails + (accountId to change(s.mails[accountId].orEmpty())))
        }
        state.value.mails[accountId]?.let { list -> io { store.cacheHeaders(accountId, list) } }
    }

    // --- Lesen ---

    fun open(mail: MailHeader) {
        val account = account(mail.accountId) ?: return
        _state.update { it.copy(screen = Screen.Read(mail), body = null) }
        action(onError = { if ((state.value.screen as? Screen.Read)?.mail?.key == mail.key) back() }) {
            val body = io { service.body(account, mail) }
            _state.update { if ((it.screen as? Screen.Read)?.mail?.key == mail.key) it.copy(body = body) else it }
            if (!mail.read) markRead(account, mail, true)
        }
    }

    fun markUnread(mail: MailHeader) {
        val account = account(mail.accountId) ?: return
        back()
        action { markRead(account, mail, false) }
    }

    private suspend fun markRead(account: Account, mail: MailHeader, read: Boolean) {
        io { service.setRead(account, mail, read) }
        putMails(account.id) { list -> list.map { if (it.key == mail.key) it.copy(read = read) else it } }
    }

    fun trash(mail: MailHeader) {
        val account = account(mail.accountId) ?: return
        back()
        action {
            io { service.trash(account, mail) }
            putMails(account.id) { list -> list.filterNot { it.key == mail.key } }
            _state.update { it.copy(message = "In den Papierkorb verschoben") }
        }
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
            _state.update { it.copy(message = "Empfänger fehlt") }
            return
        }
        _state.update { it.copy(busy = true) }
        action(always = { _state.update { it.copy(busy = false) } }) {
            val warning = io { service.send(account, draft) }
            _state.update {
                it.copy(
                    screen = (it.screen as? Screen.Compose)?.from ?: it.screen,
                    draft = null,
                    message = warning ?: "Gesendet",
                )
            }
        }
    }

    // --- Konten ---

    /** [account] hat in imapUser und smtpUser den eingegebenen Benutzernamen, [password] ist bei Microsoft leer. */
    fun addAccount(account: Account, password: String) {
        if (state.value.busy) return
        if (state.value.accounts.any { it.email.equals(account.email, ignoreCase = true) }) {
            _state.update { it.copy(message = "Dieses Konto ist schon eingerichtet") }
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
                secret = tokens.refresh ?: error("Microsoft hat kein dauerhaftes Token geliefert")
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
                    message = smtpProblem?.let { e -> "Empfang klappt, Senden noch nicht: ${explain(e)}" }
                        ?: "${working.email} ist eingerichtet",
                )
            }
            load(working)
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
            _state.update { it.copy(message = "Passwort gespeichert") }
            load(account)
        }
    }

    fun removeAccount(account: Account) {
        _state.update {
            it.copy(
                accounts = it.accounts - account,
                mails = it.mails - account.id,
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
                else -> it.copy(screen = Screen.Inbox, body = null)
            }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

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
                _state.update { it.copy(message = explain(e)) }
            } finally {
                always()
            }
        }

    private fun explain(e: Throwable): String {
        val chain = generateSequence(e) { it.cause }.take(6).toList()
        return when {
            chain.any { it is AuthenticationFailedException } ->
                "Login abgelehnt. Adresse und App-Passwort prüfen. Wurde das Hauptpasswort geändert, brauchst du ein " +
                    "neues App-Passwort (Konten > Konto antippen). (${e.message.orEmpty().trim()})"
            chain.any { it is AddressException } -> "Eine Empfängeradresse ist ungültig"
            chain.any { it is java.security.GeneralSecurityException && it !is java.security.cert.CertificateException } &&
                chain.none { it is javax.net.ssl.SSLException } ->
                "Das gespeicherte Passwort ist nicht mehr lesbar. Bitte neu eingeben (Konten > Konto antippen)."
            // GrapheneOS meldet ein entzogenes Netzwerkrecht wie ein ausgefallenes Netz, nicht als Rechtefehler.
            chain.any { it is java.net.UnknownHostException || it is java.net.SocketException } ->
                "Keine Verbindung zum Server. Internet prüfen, und in den App-Infos unter Berechtigungen, ob " +
                    "Netzwerk erlaubt ist."
            chain.any { it is java.net.SocketTimeoutException } -> "Der Server antwortet nicht"
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}
