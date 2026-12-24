package com.xaytag.mail.data

import com.sun.mail.imap.IMAPFolder
import com.sun.mail.imap.IMAPMessage
import com.sun.mail.imap.IMAPStore
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Auth
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.Security
import com.xaytag.mail.core.Server
import com.xaytag.mail.core.imapUserCandidates
import com.xaytag.mail.core.listInfoOf
import com.xaytag.mail.core.referenceIds
import java.io.File
import java.util.Date
import java.util.Properties
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.FolderNotFoundException
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.search.AndTerm
import javax.mail.search.BodyTerm
import javax.mail.search.FlagTerm
import javax.mail.search.FromStringTerm
import javax.mail.search.OrTerm
import javax.mail.search.RecipientStringTerm
import javax.mail.search.SearchTerm
import javax.mail.search.SubjectTerm

/** Was der Mail-Teil über Konten wissen muss. Getrennt von Android, damit es testbar bleibt. */
interface AccountData {
    fun secret(id: String): String
    fun setSecret(id: String, value: String)
    fun folderName(id: String, box: Box): String?
    fun setFolderName(id: String, box: Box, name: String?)
}

/**
 * Jede Aufgabe hat pro Konto ihre eigene Verbindung. So wartet das Öffnen einer Mail nicht auf einen Download
 * und ein Wischen nicht auf die Aktualisierung der Liste.
 */
enum class Lane { READ, LISTS, FILES, BACKGROUND, SEARCH }

/**
 * IMAP und SMTP. Alle Funktionen blockieren und gehören auf Dispatchers.IO.
 * [recentMs]: so lange nach der letzten Nutzung gilt eine Verbindung ungeprüft als lebendig.
 */
class MailService(
    private val accounts: AccountData,
    private val recentMs: Long = 10_000,
    private val adjust: (Properties) -> Unit = {},
) {
    private class Connection(val store: IMAPStore) {
        // Einmal merken. Eine Nachfrage bei offenem Ordner würde eine zweite Anmeldung auslösen.
        val move = store.hasCapability("MOVE")
        val uidPlus = store.hasCapability("UIDPLUS")
        var folder: IMAPFolder? = null
        var lastUsed = 0L
    }

    private val connections = ConcurrentHashMap<String, Connection>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val tokens = ConcurrentHashMap<String, Tokens>()
    private val helpers = Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }

    init { MailFormat.prepare() }

    /** Prüft die Zugangsdaten. Gibt das Konto mit dem funktionierenden IMAP-Benutzernamen zurück. */
    fun verifyImap(account: Account, credential: String): Account {
        var failure: AuthenticationFailedException? = null
        for (user in imapUserCandidates(account.provider, account.imapUser)) {
            val candidate = account.copy(imapUser = user)
            try {
                openStore(candidate, credential).close()
                return candidate
            } catch (e: AuthenticationFailedException) {
                failure = e
            }
        }
        throw failure ?: IllegalStateException("No user name")
    }

    fun verifySmtp(account: Account, credential: String) {
        val (session, protocol) = session(account, account.smtp, "smtp")
        val transport = session.getTransport(protocol)
        try {
            transport.connect(account.smtp.host, account.smtp.port, account.smtpUser, credential)
        } finally {
            transport.close()
        }
    }

    /**
     * Lädt die neuesten Mails einer Kategorie. Fehlt der Ordner auf dem Server, ist die Liste leer.
     * Von [known] wird nur der Gelesen-Status erneuert, Absender und Betreff holt die App nur für neue Mails.
     */
    fun headers(
        account: Account, category: Category, limit: Int, known: List<MailHeader>, lane: Lane,
    ): List<MailHeader> = connected(account, lane, retry = true) { connection ->
        // Immer frisch öffnen, sonst liefert die Bibliothek gemerkte Gelesen-Zustände.
        release(connection)
        val folder = folder(account, connection, category.box) ?: return@connected emptyList()
        folder.open(Folder.READ_ONLY)
        try {
            val messages = if (category == Category.UNREAD) {
                // Auf dem Server suchen, damit auch alte ungelesene Mails auftauchen.
                folder.search(FlagTerm(Flags(Flags.Flag.SEEN), false)).toList().takeLast(limit).toTypedArray()
            } else {
                val count = folder.messageCount
                if (count == 0) emptyArray() else folder.getMessages(maxOf(1, count - limit + 1), count)
            }
            if (messages.isEmpty()) emptyList() else list(account, category.box, folder, messages, known)
        } finally {
            runCatching { folder.close(false) }
        }
    }

    /** Zahl aller ungelesenen Mails im Posteingang und die 50 neuesten davon. */
    fun unread(account: Account, known: List<MailHeader>): Pair<Int, List<MailHeader>> =
        connected(account, Lane.BACKGROUND, retry = true) { connection ->
            release(connection)
            val folder = connection.store.getFolder("INBOX") as IMAPFolder
            folder.open(Folder.READ_ONLY)
            try {
                val found = folder.search(FlagTerm(Flags(Flags.Flag.SEEN), false))
                val newest = found.toList().takeLast(50).toTypedArray()
                found.size to if (newest.isEmpty()) emptyList() else list(account, Box.INBOX, folder, newest, known)
            } finally {
                runCatching { folder.close(false) }
            }
        }

    /**
     * Sucht auf dem Server in [boxes]. Alle Wörter müssen vorkommen, bei [inText] auch im Text der Mail.
     * Das kann je nach Anbieter lange dauern. Liefert höchstens [limit] neueste Treffer pro Ordner.
     */
    fun search(account: Account, boxes: List<Box>, query: String, inText: Boolean, limit: Int = 50): List<MailHeader> {
        val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        val term = AndTerm(words.map { word ->
            val places = mutableListOf<SearchTerm>(
                FromStringTerm(word), RecipientStringTerm(Message.RecipientType.TO, word), SubjectTerm(word),
            )
            if (inText) places += BodyTerm(word)
            OrTerm(places.toTypedArray())
        }.toTypedArray())
        return connected(account, Lane.SEARCH, retry = true) { connection ->
            boxes.flatMap { box ->
                release(connection)
                val folder = folder(account, connection, box) ?: return@flatMap emptyList()
                folder.open(Folder.READ_ONLY)
                try {
                    // Direkt fragen: folder.search() lädt bei einem Fehler sonst alle Mails herunter und sucht selbst.
                    val hits = folder.doCommand { protocol -> protocol.search(term) } as IntArray? ?: IntArray(0)
                    val newest = hits.sorted().takeLast(limit).toIntArray()
                    if (newest.isEmpty()) emptyList() else list(account, box, folder, folder.getMessages(newest), emptyList())
                } finally {
                    runCatching { folder.close(false) }
                }
            }
        }
    }

    private fun list(
        account: Account, box: Box, folder: IMAPFolder, messages: Array<Message>, known: List<MailHeader>,
    ): List<MailHeader> {
        folder.fetch(messages, FetchProfile().apply {
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
        })
        val validity = folder.uidValidity
        val old = known.filter { it.uidValidity == validity && it.box == box && it.messageId != null && it.listInfo != null }.associateBy { it.uid }
        val alive = messages.filterNot { it.isSet(Flags.Flag.DELETED) }
        val fresh = alive.filter { folder.getUID(it) !in old }
        if (fresh.isNotEmpty()) {
            folder.fetch(fresh.toTypedArray(), FetchProfile().apply {
                add(FetchProfile.Item.ENVELOPE)
                add("References")
                add("List-Unsubscribe")
                add("List-Unsubscribe-Post")
                add("List-Id")
            })
        }
        return alive.map { message ->
            old[folder.getUID(message)]?.let { return@map it.copy(read = message.isSet(Flags.Flag.SEEN)) }
            val from = runCatching { message.from?.firstOrNull() as? InternetAddress }.getOrNull()
            val to = runCatching {
                message.getRecipients(Message.RecipientType.TO)?.firstOrNull() as? InternetAddress
            }.getOrNull()
            MailHeader(
                accountId = account.id,
                uidValidity = validity,
                uid = folder.getUID(message),
                fromName = from?.personal.orEmpty(),
                fromAddress = from?.address.orEmpty(),
                subject = message.subject.orEmpty(),
                dateMillis = (message.receivedDate ?: message.sentDate ?: Date(0)).time,
                read = message.isSet(Flags.Flag.SEEN),
                box = box,
                toName = to?.personal.orEmpty(),
                toAddress = to?.address.orEmpty(),
                messageId = (message as MimeMessage).messageID.orEmpty(),
                references = referenceIds(
                    runCatching { message.getHeader("References", " ") }.getOrNull(),
                    runCatching { (message as? IMAPMessage)?.inReplyTo }.getOrNull(),
                ),
                listInfo = runCatching {
                    listInfoOf(
                        message.getHeader("List-Unsubscribe", " "), message.getHeader("List-Unsubscribe-Post", " "),
                        message.getHeader("List-Id", " "),
                    )
                }.getOrDefault(""),
            )
        }.reversed()
    }

    /** Baut die Verbindung zum Lesen schon auf, bevor jemand eine Mail antippt. */
    fun warm(account: Account): Unit = connected(account, Lane.READ, retry = true) { kept(account, it, Box.INBOX) }

    fun body(account: Account, mail: MailHeader, lane: Lane = Lane.READ): MailBody = connected(account, lane, retry = true) { connection ->
        val folder = kept(account, connection, mail.box)
        val message = find(folder, mail)
        // Alles in einer Anfrage holen statt einzeln bei jedem Zugriff.
        folder.fetch(arrayOf(message), FetchProfile().apply {
            add(FetchProfile.Item.ENVELOPE)
            add(FetchProfile.Item.CONTENT_INFO)
            add("In-Reply-To")
            add("References")
        })
        MailFormat.read(message as MimeMessage, mail)
    }

    /** Lädt einen Anhang in [target]. [index] stammt aus [MailBody.attachments]. */
    fun download(account: Account, mail: MailHeader, index: Int, target: File): Unit =
        connected(account, Lane.FILES, retry = true) { connection ->
            val content = MailFormat.structure(find(kept(account, connection, mail.box), mail))
            val part = content.attachments.getOrNull(index)?.first ?: error("This attachment no longer exists")
            part.inputStream.use { input -> target.outputStream().use { input.copyTo(it, 1 shl 16) } }
        }

    /** Ändert viele Mails eines Ordners mit einem einzigen Befehl. */
    fun setRead(account: Account, mails: List<MailHeader>, read: Boolean): Unit =
        connected(account, Lane.READ, retry = true) { connection ->
            val folder = kept(account, connection, mails.first().box)
            folder.setFlags(find(folder, mails).map { it.second }.toTypedArray(), Flags(Flags.Flag.SEEN), read)
        }

    /**
     * Verschiebt Mails eines Ordners, löscht nie endgültig. Gibt sie am neuen Ort zurück, damit man es rückgängig
     * machen kann. Verrät der Server den neuen Ort nicht, ist die Liste leer.
     */
    fun move(account: Account, mails: List<MailHeader>, to: Box, lane: Lane = Lane.READ): List<MailHeader> =
        connected(account, lane, retry = false) { connection ->
            val target = folder(account, connection, to)
                ?: error("This mailbox has no ${to.label} folder. Nothing was moved.")
            val folder = kept(account, connection, mails.first().box)
            val found = find(folder, mails)
            val messages = found.map { it.second }.toTypedArray()
            val ids = if (connection.move) {
                if (connection.uidPlus) folder.moveUIDMessages(messages, target) else {
                    folder.moveMessages(messages, target)
                    null
                }
            } else {
                val copied = if (connection.uidPlus) folder.copyUIDMessages(messages, target) else {
                    folder.copyMessages(messages, target)
                    null
                }
                folder.setFlags(messages, Flags(Flags.Flag.DELETED), true)
                // Nur diese Mails aufräumen. Ohne UIDPLUS bleiben sie als gelöscht markiert und werden ausgeblendet.
                if (connection.uidPlus) folder.expunge(messages)
                copied
            }
            ids?.toList().orEmpty().zip(found).mapNotNull { (id, pair) ->
                id?.let { pair.first.copy(box = to, uidValidity = it.uidvalidity, uid = it.uid) }
            }
        }

    /** Stand eines Ordners, bevor man ihn leert. Was danach ankommt, bleibt verschont. */
    data class Contents(val count: Int, val uidValidity: Long, val lastUid: Long)

    fun contents(account: Account, box: Box): Contents = connected(account, Lane.READ, retry = true) { connection ->
        if (folder(account, connection, box) == null) return@connected Contents(0, 0, 0)
        val folder = kept(account, connection, box)
        val count = folder.messageCount
        Contents(count, folder.uidValidity, if (count == 0) 0 else folder.getUID(folder.getMessage(count)))
    }

    /** Löscht endgültig. Nur aus Papierkorb und Spam, und nur nach Rückfrage in der Oberfläche. */
    fun deleteForever(account: Account, mails: List<MailHeader>): Unit =
        connected(account, Lane.READ, retry = false) { connection ->
            val folder = kept(account, connection, mails.first().box)
            erase(connection, folder, mails.first().box, find(folder, mails).map { it.second })
        }

    fun empty(account: Account, box: Box, contents: Contents): Unit = connected(account, Lane.READ, retry = false) { connection ->
        if (contents.count == 0) return@connected
        val folder = kept(account, connection, box)
        check(folder.uidValidity == contents.uidValidity) { "This folder has changed. Nothing was deleted." }
        erase(connection, folder, box, folder.getMessagesByUID(1, contents.lastUid).filterNotNull())
    }

    private fun erase(connection: Connection, folder: IMAPFolder, box: Box, messages: List<Message>) {
        check(box == Box.TRASH || box == Box.SPAM) { "Only mails in Trash or Spam can be deleted forever." }
        if (messages.isEmpty()) return
        folder.setFlags(messages.toTypedArray(), Flags(Flags.Flag.DELETED), true)
        // Manche Server (Gmail) räumen schon beim Markieren auf.
        val left = messages.filterNot { it.isExpunged }.toTypedArray()
        if (left.isEmpty()) return
        if (connection.uidPlus) folder.expunge(left) else folder.expunge()
    }

    /**
     * Sendet die Mail und kehrt zurück, sobald der Server sie angenommen hat. Legt der Anbieter gesendete Mails nicht
     * selbst ab, kommt das als Nacharbeit zurück: dafür muss die ganze Mail ein zweites Mal hochgeladen werden.
     */
    fun send(account: Account, draft: Draft): (() -> Unit)? {
        val (session, protocol) = session(account, account.smtp, "smtp")
        val message = MailFormat.build(session, account, draft, strict = true)
        val transport = session.getTransport(protocol)
        try {
            transport.connect(account.smtp.host, account.smtp.port, account.smtpUser, credential(account))
            transport.sendMessage(message, message.allRecipients)
        } finally {
            helpers.execute { runCatching { transport.close() } }
        }
        if (!account.provider.storeSent) return null
        return {
            message.setFlag(Flags.Flag.SEEN, true)
            append(account, Box.SENT, message)
        }
    }

    /** Legt den Entwurf auf dem Server ab. */
    fun saveDraft(account: Account, draft: Draft) {
        val message = MailFormat.build(Session.getInstance(Properties()), account, draft, strict = false)
        message.setFlag(Flags.Flag.DRAFT, true)
        message.setFlag(Flags.Flag.SEEN, true)
        append(account, Box.DRAFTS, message)
    }

    private fun append(account: Account, box: Box, message: MimeMessage) =
        connected(account, Lane.BACKGROUND, retry = false) { connection ->
            val folder = folder(account, connection, box) ?: error("This mailbox has no ${box.label} folder")
            release(connection)
            folder.appendMessages(arrayOf<Message>(message))
        }

    /** Schließt eine Verbindung, die vorerst nicht mehr gebraucht wird. */
    fun close(accountId: String, lane: Lane) {
        val key = "$accountId/$lane"
        // Wartet, bis eine laufende Aufgabe fertig ist.
        synchronized(locks.computeIfAbsent(key) { Any() }) { discard(key) }
    }

    fun forget(accountId: String) {
        tokens.remove(accountId)
        Lane.entries.forEach { close(accountId, it) }
    }

    // --- Verbindung ---

    /** Mit [retry] wird bei einer kaputten alten Verbindung einmal neu verbunden. Nur wo Wiederholen nichts schadet. */
    private fun <T> connected(account: Account, lane: Lane, retry: Boolean, block: (Connection) -> T): T {
        val key = "${account.id}/$lane"
        return synchronized(locks.computeIfAbsent(key) { Any() }) {
            val reused = living(key)
            try {
                run(key, reused ?: connect(account, key), block)
            } catch (e: Exception) {
                discard(key)
                // IllegalStateException meldet die Bibliothek, wenn der Server die Verbindung geschlossen hat.
                if (e !is MessagingException && e !is IllegalStateException) throw e
                val renamed = e is FolderNotFoundException
                if (renamed) Box.entries.forEach { accounts.setFolderName(account.id, it, null) }
                if (!retry || e is AuthenticationFailedException || (reused == null && !renamed)) throw e
                run(key, connect(account, key), block)
            }
        }
    }

    private fun <T> run(key: String, connection: Connection, block: (Connection) -> T): T =
        block(connection).also {
            connection.lastUsed = System.currentTimeMillis()
            connections[key] = connection
        }

    private fun connect(account: Account, key: String) =
        Connection(openStore(account, credential(account))).also { connections[key] = it }

    /**
     * Gibt die Verbindung nur zurück, wenn sie noch antwortet. Nach einem Netzwechsel oder einer Pause sind sie oft tot,
     * ohne dass es jemand meldet. Statt auf den langen Timeout zu warten, geben wir ihr nur kurz Zeit.
     */
    private fun living(key: String): Connection? {
        val connection = connections[key] ?: return null
        val idle = System.currentTimeMillis() - connection.lastUsed
        if (idle < recentMs) return connection
        val alive = idle < MAX_IDLE_MS && runCatching {
            helpers.submit(Callable { connection.folder?.isOpen ?: connection.store.isConnected })
                .get(PROBE_MS, TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        if (alive) return connection
        discard(key)
        return null
    }

    /** Abmelden kann bei einer toten Verbindung lange dauern, also nebenbei. */
    private fun discard(key: String) {
        val old = connections.remove(key) ?: return
        helpers.execute { runCatching { old.store.close() } }
    }

    /** Der zuletzt benutzte Ordner bleibt offen. Das spart bei jeder Aktion mehrere Anfragen. */
    private fun kept(account: Account, connection: Connection, box: Box): IMAPFolder {
        val wanted = folder(account, connection, box) ?: error("Folder not found")
        connection.folder?.let { if (it.fullName == wanted.fullName && it.isOpen) return it }
        release(connection)
        wanted.open(Folder.READ_WRITE)
        connection.folder = wanted
        return wanted
    }

    private fun release(connection: Connection) {
        connection.folder?.let { runCatching { it.close(false) } }
        connection.folder = null
    }

    /** Findet den Ordner über seine Kennung, sonst über den Namen, und merkt sich das Ergebnis. */
    private fun folder(account: Account, connection: Connection, box: Box): IMAPFolder? {
        val store = connection.store
        if (box == Box.INBOX) return store.getFolder("INBOX") as IMAPFolder
        accounts.folderName(account.id, box)?.let { return store.getFolder(it) as IMAPFolder }
        release(connection)
        val all = store.defaultFolder.list("*").filterIsInstance<IMAPFolder>()
        val found = box.attributes.firstNotNullOfOrNull { wanted ->
            all.firstOrNull { f -> f.attributes.any { it.equals(wanted, ignoreCase = true) } }
        } ?: box.names.firstNotNullOfOrNull { name -> all.firstOrNull { it.name.equals(name, ignoreCase = true) } }
        return found?.also { accounts.setFolderName(account.id, box, it.fullName) }
    }

    private fun openStore(account: Account, credential: String): IMAPStore {
        val (session, protocol) = session(account, account.imap, "imap")
        val store = session.getStore(protocol) as IMAPStore
        store.connect(account.imap.host, account.imap.port, account.imapUser, credential)
        return store
    }

    private fun session(account: Account, server: Server, base: String): Pair<Session, String> {
        val ssl = server.security == Security.SSL
        val protocol = if (ssl) base + "s" else base
        val p = "mail.$protocol"
        val properties = Properties()
        properties["$p.ssl.checkserveridentity"] = "true"
        properties["$p.connectiontimeout"] = "10000"
        properties["$p.timeout"] = "20000"
        properties["$p.writetimeout"] = "30000"
        if (!ssl) {
            // Pflicht: ohne Verschlüsselung wird die Verbindung abgebrochen.
            properties["$p.starttls.enable"] = "true"
            properties["$p.starttls.required"] = "true"
        }
        if (base == "imap") {
            properties["$p.peek"] = "true"
            properties["$p.connectionpooltimeout"] = "$MAX_IDLE_MS"
            // Anhänge in einem Stück laden. Bei Teilstücken muss der Server die Mail jedes Mal neu aufbereiten.
            properties["$p.partialfetch"] = "false"
        } else {
            properties["$p.auth"] = "true"
            properties["$p.localhost"] = "localhost"
            properties["$p.quitwait"] = "false"
        }
        if (account.provider.auth == Auth.MICROSOFT) properties["$p.auth.mechanisms"] = "XOAUTH2"
        adjust(properties)
        return Session.getInstance(properties) to protocol
    }

    private fun credential(account: Account): String {
        if (account.provider.auth == Auth.PASSWORD) return accounts.secret(account.id)
        return synchronized(tokens) {
            tokens[account.id]?.takeIf { it.expiresAt > System.currentTimeMillis() }?.access ?: run {
                val fresh = MicrosoftAuth.refresh(account.clientId, accounts.secret(account.id))
                fresh.refresh?.let { accounts.setSecret(account.id, it) }
                tokens[account.id] = fresh
                fresh.access
            }
        }
    }

    private fun find(folder: IMAPFolder, mail: MailHeader): Message = find(folder, listOf(mail)).single().second

    /** Mails, die ein anderes Gerät inzwischen gelöscht hat, fallen heraus, solange noch welche übrig sind. */
    private fun find(folder: IMAPFolder, mails: List<MailHeader>): List<Pair<MailHeader, Message>> {
        check(mails.all { it.uidValidity == folder.uidValidity }) { "This folder has changed. Please refresh." }
        val messages = folder.getMessagesByUID(mails.map { it.uid }.toLongArray()).filterNotNull()
            .filterNot { it.isExpunged }.associateBy { folder.getUID(it) }
        return mails.mapNotNull { mail -> messages[mail.uid]?.let { mail to it } }
            .ifEmpty { error("This mail no longer exists on the server.") }
    }

    private companion object {
        const val PROBE_MS = 1_500L
        const val MAX_IDLE_MS = 600_000L
    }
}
