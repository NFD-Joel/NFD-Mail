package com.xaytag.mail.data

import com.sun.mail.imap.IMAPFolder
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
import java.util.Date
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.activation.CommandMap
import javax.activation.MailcapCommandMap
import javax.mail.AuthenticationFailedException
import javax.mail.FetchProfile
import javax.mail.Flags
import javax.mail.Folder
import javax.mail.FolderNotFoundException
import javax.mail.Message
import javax.mail.MessagingException
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.UIDFolder
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeUtility
import javax.mail.search.FlagTerm

/** IMAP und SMTP. Alle Funktionen blockieren und gehören auf Dispatchers.IO. */
class MailService(private val accounts: AccountStore) {
    private val stores = ConcurrentHashMap<String, IMAPStore>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val tokens = ConcurrentHashMap<String, Tokens>()
    private val lastUsed = ConcurrentHashMap<String, Long>()

    init {
        // Android findet die Mailcap-Datei der Bibliothek nicht immer, also fest eintragen.
        val map = MailcapCommandMap()
        map.addMailcap("text/plain;; x-java-content-handler=com.sun.mail.handlers.text_plain")
        map.addMailcap("text/html;; x-java-content-handler=com.sun.mail.handlers.text_html")
        map.addMailcap("text/xml;; x-java-content-handler=com.sun.mail.handlers.text_xml")
        map.addMailcap("multipart/*;; x-java-content-handler=com.sun.mail.handlers.multipart_mixed")
        map.addMailcap("message/rfc822;; x-java-content-handler=com.sun.mail.handlers.message_rfc822")
        CommandMap.setDefaultCommandMap(map)
    }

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
     * [background] nutzt eine eigene Verbindung, damit Vorladen nichts blockiert.
     */
    fun headers(
        account: Account, category: Category, limit: Int, known: List<MailHeader>, background: Boolean,
    ): List<MailHeader> = reading(account, if (background) BACKGROUND else MAIN) { store ->
        val source = folder(account, store, category.box) ?: return@reading emptyList()
        source.use(write = false) { folder ->
            val messages = if (category == Category.UNREAD) {
                // Auf dem Server suchen, damit auch alte ungelesene Mails auftauchen.
                folder.search(FlagTerm(Flags(Flags.Flag.SEEN), false)).toList().takeLast(limit).toTypedArray()
            } else {
                val count = folder.messageCount
                if (count == 0) emptyArray() else folder.getMessages(maxOf(1, count - limit + 1), count)
            }
            if (messages.isEmpty()) emptyList() else read(account, category.box, folder, messages, known)
        }
    }

    private fun read(
        account: Account, box: Box, folder: IMAPFolder, messages: Array<Message>, known: List<MailHeader>,
    ): List<MailHeader> {
        folder.fetch(messages, FetchProfile().apply {
            add(FetchProfile.Item.FLAGS)
            add(UIDFolder.FetchProfileItem.UID)
        })
        val validity = folder.uidValidity
        val old = known.filter { it.uidValidity == validity && it.box == box }.associateBy { it.uid }
        val alive = messages.filterNot { it.isSet(Flags.Flag.DELETED) }
        val fresh = alive.filter { folder.getUID(it) !in old }
        if (fresh.isNotEmpty()) {
            folder.fetch(fresh.toTypedArray(), FetchProfile().apply { add(FetchProfile.Item.ENVELOPE) })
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
            )
        }.reversed()
    }

    fun body(account: Account, mail: MailHeader): MailBody = reading(account, MAIN) { store ->
        val source = folder(account, store, mail.box) ?: error("Folder not found")
        source.use(write = false) { folder -> bodyOf(folder, mail) }
    }

    private fun bodyOf(folder: IMAPFolder, mail: MailHeader): MailBody {
        val message = find(folder, mail) as MimeMessage
        val content = Content()
        collect(message, content)
        return MailBody(
            html = content.html,
            text = content.text,
            attachments = content.attachments,
            to = message.getRecipients(Message.RecipientType.TO)?.joinToString(", ") { readable(it.toString()) }.orEmpty(),
            replyTo = if (mail.box == Box.SENT) mail.toAddress
            else (message.replyTo?.firstOrNull() as? InternetAddress)?.address ?: mail.fromAddress,
            messageId = message.messageID,
            references = message.getHeader("References", " "),
        )
    }

    fun setRead(account: Account, mail: MailHeader, read: Boolean): Unit = open(account, mail.box, write = true) { folder ->
        find(folder, mail).setFlag(Flags.Flag.SEEN, read)
    }

    /**
     * Verschiebt eine Mail, löscht nie endgültig. Gibt die Mail am neuen Ort zurück, damit man es rückgängig machen
     * kann, oder null, wenn der Server den neuen Ort nicht verrät.
     */
    fun move(account: Account, mail: MailHeader, to: Box): MailHeader? = connected(account) { store ->
        val target = folder(account, store, to) ?: error("This mailbox has no ${to.label} folder. Nothing was moved.")
        val source = folder(account, store, mail.box) ?: error("Folder not found")
        source.use(write = true) { folder ->
            val messages = arrayOf(find(folder, mail))
            val uidPlus = store.hasCapability("UIDPLUS")
            val ids = if (store.hasCapability("MOVE")) {
                if (uidPlus) folder.moveUIDMessages(messages, target) else {
                    folder.moveMessages(messages, target)
                    null
                }
            } else {
                val copied = if (uidPlus) folder.copyUIDMessages(messages, target) else {
                    folder.copyMessages(messages, target)
                    null
                }
                messages[0].setFlag(Flags.Flag.DELETED, true)
                // Nur diese eine Mail aufräumen. Ohne UIDPLUS bleibt sie als gelöscht markiert und wird ausgeblendet.
                if (uidPlus) folder.expunge(messages)
                copied
            }
            ids?.firstOrNull()?.let { mail.copy(box = to, uidValidity = it.uidvalidity, uid = it.uid) }
        }
    }

    /** Sendet die Mail. Gibt eine Warnung zurück, wenn nur das Ablegen in "Gesendet" fehlschlug. */
    fun send(account: Account, draft: Draft): String? {
        val (session, protocol) = session(account, account.smtp, "smtp")
        val message = PrivateMessage(session, account.email.substringAfter('@'))
        message.setFrom(InternetAddress(account.email, account.name.ifBlank { null }, "UTF-8"))
        message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(draft.to, true))
        if (draft.cc.isNotBlank()) message.setRecipients(Message.RecipientType.CC, InternetAddress.parse(draft.cc, true))
        message.setSubject(draft.subject, "UTF-8")
        message.setText(draft.text, "UTF-8")
        message.sentDate = Date()
        draft.inReplyTo?.let { id ->
            message.setHeader("In-Reply-To", id)
            message.setHeader("References", MimeUtility.fold(12, listOfNotNull(draft.references, id).joinToString(" ")))
        }
        message.saveChanges()

        val transport = session.getTransport(protocol)
        try {
            transport.connect(account.smtp.host, account.smtp.port, account.smtpUser, credential(account))
            transport.sendMessage(message, message.allRecipients)
        } finally {
            runCatching { transport.close() }
        }

        if (!account.provider.storeSent) return null
        return runCatching {
            connected(account) { store ->
                val sent = folder(account, store, Box.SENT) ?: error("Folder not found")
                message.setFlag(Flags.Flag.SEEN, true)
                sent.appendMessages(arrayOf<Message>(message))
            }
        }.exceptionOrNull()?.let { "Sent, but not saved to the Sent folder: ${it.message}" }
    }

    fun forget(accountId: String) {
        tokens.remove(accountId)
        listOf(MAIN, BACKGROUND).forEach { drop("$accountId/$it") }
    }

    // --- Verbindung ---

    private fun <T> connected(account: Account, lane: String = MAIN, block: (IMAPStore) -> T): T {
        val key = "${account.id}/$lane"
        return synchronized(locks.computeIfAbsent(key) { Any() }) {
            // isConnected fragt den Server. Kurz nach der letzten Nutzung sparen wir uns das.
            val recent = System.currentTimeMillis() - (lastUsed[key] ?: 0) < RECENT_MS
            val store = stores[key]?.takeIf { recent || it.isConnected }
                ?: openStore(account, credential(account)).also { stores[key] = it }
            // Schlägt etwas fehl, wird die Verbindung beim nächsten Mal wieder geprüft.
            lastUsed.remove(key)
            block(store).also { lastUsed[key] = System.currentTimeMillis() }
        }
    }

    /** Wie [connected], versucht es aber einmal neu, wenn eine alte Verbindung inzwischen tot ist. Nur zum Lesen. */
    private fun <T> reading(account: Account, lane: String, block: (IMAPStore) -> T): T {
        val key = "${account.id}/$lane"
        val reused = stores.containsKey(key)
        return try {
            connected(account, lane, block)
        } catch (e: Exception) {
            // IllegalStateException meldet die Bibliothek, wenn der Server die Verbindung geschlossen hat.
            if (e !is MessagingException && e !is IllegalStateException) throw e
            if (e is FolderNotFoundException) {
                Box.entries.forEach { accounts.setFolderName(account.id, it, null) }
            } else if (!reused || e is AuthenticationFailedException) {
                throw e
            }
            drop(key)
            connected(account, lane, block)
        }
    }

    private fun drop(key: String) {
        lastUsed.remove(key)
        stores.remove(key)?.let { runCatching { it.close() } }
    }

    private fun <T> open(account: Account, box: Box, write: Boolean, block: (IMAPFolder) -> T): T =
        connected(account) { store -> (folder(account, store, box) ?: error("Folder not found")).use(write, block) }

    private fun <T> IMAPFolder.use(write: Boolean, block: (IMAPFolder) -> T): T {
        open(if (write) Folder.READ_WRITE else Folder.READ_ONLY)
        try {
            return block(this)
        } finally {
            runCatching { close(false) }
        }
    }

    /** Findet den Ordner über seine Kennung, sonst über den Namen, und merkt sich das Ergebnis. */
    private fun folder(account: Account, store: IMAPStore, box: Box): IMAPFolder? {
        if (box == Box.INBOX) return store.getFolder("INBOX") as IMAPFolder
        accounts.folderName(account.id, box)?.let { return store.getFolder(it) as IMAPFolder }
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
        properties["$p.connectiontimeout"] = "15000"
        properties["$p.timeout"] = "20000"
        properties["$p.writetimeout"] = "30000"
        properties["$p.peek"] = "true"
        if (!ssl) {
            // Pflicht: ohne Verschlüsselung wird die Verbindung abgebrochen.
            properties["$p.starttls.enable"] = "true"
            properties["$p.starttls.required"] = "true"
        }
        if (base == "imap") {
            // Verbindungen offen halten. Mit den Standardwerten meldet sich die Bibliothek ständig neu an.
            properties["$p.connectionpoolsize"] = "3"
            properties["$p.connectionpooltimeout"] = "300000"
            properties["$p.separatestoreconnection"] = "true"
            properties["$p.servertimeout"] = "$RECENT_MS"
            // Texte in einem Stück laden statt in vielen kleinen Anfragen.
            properties["$p.partialfetch"] = "false"
        }
        if (base == "smtp") {
            properties["$p.auth"] = "true"
            properties["$p.localhost"] = "localhost"
        }
        if (account.provider.auth == Auth.MICROSOFT) properties["$p.auth.mechanisms"] = "XOAUTH2"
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

    // --- Hilfen ---

    private fun find(folder: IMAPFolder, mail: MailHeader): Message {
        check(folder.uidValidity == mail.uidValidity) { "This folder has changed. Please refresh." }
        return folder.getMessageByUID(mail.uid) ?: error("This mail no longer exists on the server.")
    }

    private class Content {
        var html: String? = null
        var text: String? = null
        val attachments = mutableListOf<String>()
    }

    private fun collect(part: Part, out: Content) {
        val fileName = part.fileName
        when {
            fileName != null || Part.ATTACHMENT.equals(part.disposition, ignoreCase = true) ->
                out.attachments += fileName?.let(::readable) ?: "Unnamed"
            part.isMimeType("text/html") -> if (out.html == null) out.html = textOf(part)
            part.isMimeType("text/*") -> if (out.text == null) out.text = textOf(part)
            part.isMimeType("multipart/*") -> {
                val multipart = part.content as Multipart
                for (i in 0 until multipart.count) collect(multipart.getBodyPart(i), out)
            }
            part.isMimeType("message/rfc822") -> out.attachments += "Forwarded mail"
        }
    }

    /** Fällt bei unbekanntem Zeichensatz auf UTF-8 zurück, statt die Mail gar nicht zu zeigen. */
    private fun textOf(part: Part): String =
        runCatching { part.content as String }.getOrElse { part.inputStream.use { s -> s.readBytes().toString(Charsets.UTF_8) } }

    private fun readable(value: String): String = runCatching { MimeUtility.decodeText(value) }.getOrDefault(value)

    private companion object {
        const val MAIN = "main"
        const val BACKGROUND = "background"
        const val RECENT_MS = 30_000L
    }

    /** Verhindert, dass Gerätename oder lokale IP in der Message-ID landen. */
    private class PrivateMessage(session: Session, private val domain: String) : MimeMessage(session) {
        override fun updateMessageID() = setHeader("Message-ID", "<${UUID.randomUUID()}@$domain>")
    }
}
