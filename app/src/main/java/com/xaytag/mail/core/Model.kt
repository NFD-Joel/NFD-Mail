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
        "Nimm deine @icloud.com-Adresse, nicht die Apple-ID (falls die anders lautet). Als Passwort brauchst " +
            "du ein app-spezifisches Passwort: account.apple.com > Anmeldung und Sicherheit. Die " +
            "Zwei-Faktor-Authentifizierung muss dafür aktiv sein.",
        "https://account.apple.com",
    ),
    GMAIL(
        "Gmail",
        Server("imap.gmail.com", 993, Security.SSL),
        Server("smtp.gmail.com", 587, Security.STARTTLS),
        Auth.PASSWORD, false,
        "Du brauchst ein App-Passwort: myaccount.google.com/apppasswords. Die Bestätigung in zwei Schritten " +
            "muss dafür aktiv sein.",
        "https://myaccount.google.com/apppasswords",
    ),
    OUTLOOK(
        "Outlook",
        Server("outlook.office365.com", 993, Security.SSL),
        Server("smtp-mail.outlook.com", 587, Security.STARTTLS),
        Auth.MICROSOFT, false,
        "Microsoft erlaubt nur OAuth. Du brauchst eine Client-ID (siehe README) und musst IMAP in den " +
            "Outlook.com-Einstellungen einschalten.",
    ),
    CUSTOM(
        "Anderes",
        Server("", 993, Security.SSL),
        Server("", 587, Security.STARTTLS),
        Auth.PASSWORD, true,
        "Serverdaten bekommst du von deinem Mail-Anbieter.",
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

data class MailHeader(
    val accountId: String,
    val uidValidity: Long,
    val uid: Long,
    val fromName: String,
    val fromAddress: String,
    val subject: String,
    val dateMillis: Long,
    val read: Boolean,
) {
    val key: String get() = "$accountId/$uidValidity/$uid"
}

data class MailBody(
    val html: String?,
    val text: String?,
    val attachments: List<String>,
    val to: String,
    val replyTo: String,
    val messageId: String?,
    val references: String?,
)

data class Draft(
    val accountId: String,
    val to: String = "",
    val cc: String = "",
    val subject: String = "",
    val text: String = "",
    val inReplyTo: String? = null,
    val references: String? = null,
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
