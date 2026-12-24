package com.xaytag.mail.core

enum class Security { SSL, STARTTLS }
enum class Auth { PASSWORD, MICROSOFT }

data class Server(val host: String, val port: Int, val security: Security)

enum class Provider(
    val label: String,
    val imap: Server,
    val smtp: Server,
    val auth: Auth,
    /** Server legt gesendete Mails nicht selbst ab, also macht es die App. */
    val storeSent: Boolean,
    val hint: String,
    /** Seite, auf der man das App-Passwort erstellt. */
    val passwordUrl: String? = null,
) {
    ICLOUD(
        "iCloud",
        Server("imap.mail.me.com", 993, Security.SSL),
        Server("smtp.mail.me.com", 587, Security.STARTTLS),
        Auth.PASSWORD, true,
        "Use your @icloud.com address, not your Apple ID (if that is a different one). The password must be an " +
            "app-specific password: account.apple.com > Sign-In and Security. Two-factor authentication has to be on.",
        "https://account.apple.com",
    ),
    GMAIL(
        "Gmail",
        Server("imap.gmail.com", 993, Security.SSL),
        Server("smtp.gmail.com", 587, Security.STARTTLS),
        Auth.PASSWORD, false,
        "You need an app password: myaccount.google.com/apppasswords. 2-Step Verification has to be on.",
        "https://myaccount.google.com/apppasswords",
    ),
    OUTLOOK(
        "Outlook",
        Server("outlook.office365.com", 993, Security.SSL),
        Server("smtp-mail.outlook.com", 587, Security.STARTTLS),
        Auth.MICROSOFT, false,
        "Microsoft only allows OAuth. You need a client ID (see README) and have to turn on IMAP in the " +
            "Outlook.com settings.",
    ),
    CUSTOM(
        "Other",
        Server("", 993, Security.SSL),
        Server("", 587, Security.STARTTLS),
        Auth.PASSWORD, true,
        "Your mail provider can tell you the server details.",
    ),
}

data class Account(
    val id: String,
    val provider: Provider,
    val name: String,
    val email: String,
    val imapUser: String,
    val smtpUser: String,
    val imap: Server,
    val smtp: Server,
    val clientId: String = "",
)

/** Ordner auf dem Server. [attributes] sind die Kennungen nach RFC 6154, [names] die Ausweichnamen. */
enum class Box(val label: String, val attributes: List<String>, val names: List<String>) {
    INBOX("Inbox", emptyList(), listOf("INBOX")),
    SENT("Sent", listOf("\\Sent"), listOf("Sent", "Sent Messages", "Sent Items", "Gesendet")),
    DRAFTS("Drafts", listOf("\\Drafts"), listOf("Drafts", "Entwürfe")),
    // Gmail hat kein eigenes Archiv, dort ist es "Alle Nachrichten".
    ARCHIVE("Archive", listOf("\\Archive", "\\All"), listOf("Archive", "Archives", "Archiv")),
    SPAM("Spam", listOf("\\Junk"), listOf("Junk", "Spam", "Junk Email", "Junk E-mail", "Bulk Mail")),
    TRASH("Trash", listOf("\\Trash"), listOf("Trash", "Deleted Messages", "Deleted Items", "Deleted", "Papierkorb")),
}

/** Kategorien, die man im Posteingang auswählen kann. */
enum class Category(val label: String, val box: Box) {
    INBOX("Inbox", Box.INBOX),
    UNREAD("Unread", Box.INBOX),
    SENT("Sent", Box.SENT),
    DRAFTS("Drafts", Box.DRAFTS),
    ARCHIVE("Archive", Box.ARCHIVE),
    SPAM("Spam", Box.SPAM),
    TRASH("Trash", Box.TRASH),
}

data class MailHeader(
    val accountId: String,
    val uidValidity: Long,
    val uid: Long,
    val fromName: String,
    val fromAddress: String,
    val subject: String,
    val dateMillis: Long,
    val read: Boolean,
    val box: Box = Box.INBOX,
    val toName: String = "",
    val toAddress: String = "",
    /** null: noch nicht geladen, etwa aus dem Speicher einer älteren Version. Leer: die Mail hat keine. */
    val messageId: String? = null,
    val references: List<String> = emptyList(),
    /** Angaben einer Mailingliste, siehe [listInfoOf]. null: noch nicht geladen. */
    val listInfo: String? = null,
) {
    val key: String get() = "$accountId/${box.name}/$uidValidity/$uid"

    private val outgoing: Boolean get() = box == Box.SENT || box == Box.DRAFTS

    /** Die andere Person: bei gesendeten Mails der Empfänger, sonst der Absender. */
    val personAddress: String get() = if (outgoing) toAddress else fromAddress
    val person: String
        get() = (if (outgoing) toName else fromName).ifBlank { personAddress }.ifBlank { "Unknown" }
}

data class MailBody(
    val html: String?,
    val text: String?,
    val attachments: List<Attachment>,
    /** Empfänger so, wie sie in ein Adressfeld gehören. */
    val to: String,
    val cc: String,
    val bcc: String,
    val toAll: List<String>,
    val ccAll: List<String>,
    val replyTo: String,
    val messageId: String?,
    val inReplyTo: String?,
    val references: String?,
)

/**
 * iCloud verlangt beim IMAP-Login meist nur den Teil vor dem @, bei SMTP aber die volle Adresse.
 * Daran scheitern viele Clients. Wir probieren beides.
 */
fun imapUserCandidates(provider: Provider, login: String): List<String> =
    if (provider == Provider.ICLOUD && '@' in login) listOf(login.substringBefore('@'), login) else listOf(login)

/** Google zeigt App-Passwörter in Vierergruppen mit Leerzeichen an. */
fun cleanPassword(provider: Provider, raw: String): String =
    if (provider == Provider.GMAIL || provider == Provider.ICLOUD) raw.filterNot { it.isWhitespace() } else raw.trim()

/** Nur für einen Hinweis, blockiert nichts: Apple vergibt App-Passwörter im Format xxxx-xxxx-xxxx-xxxx. */
fun looksWrong(provider: Provider, password: String): Boolean =
    provider == Provider.ICLOUD && password.isNotBlank() &&
        !Regex("[a-z]{4}(-[a-z]{4}){3}").matches(cleanPassword(provider, password))
