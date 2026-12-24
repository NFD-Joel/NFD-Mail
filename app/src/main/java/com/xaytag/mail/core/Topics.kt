package com.xaytag.mail.core

/** Kategorie, in die die App Mails einsortiert. Nur in der App, auf dem Server ändert sich nichts. */
data class Topic(val id: String, val name: String, val hint: String = "")

val builtInTopics = listOf(
    Topic("personal", "Personal", "Mails written by people"),
    Topic("work", "Work", "Senders you assign"),
    Topic("school", "School", "Schools and universities, and senders you assign"),
    Topic("bills", "Bills", "Invoices, payments, statements"),
    Topic("orders", "Orders", "Purchases and deliveries"),
    Topic("accounts", "Accounts", "Sign-in codes and security messages"),
    Topic("updates", "Updates", "Automatic messages"),
    Topic("newsletters", "Newsletters", "Mailing lists and offers"),
)

/** [rules]: Adresse oder "@domain" auf die Kennung der Kategorie. [hidden]: ausgeschaltete Kategorien. */
data class TopicSettings(
    val on: Boolean = true,
    val hidden: Set<String> = emptySet(),
    val custom: List<String> = emptyList(),
    val rules: Map<String, String> = emptyMap(),
) {
    val all: List<Topic> get() = builtInTopics + custom.map { Topic(customId(it), it, "Senders you assign") }
    val shown: List<Topic> get() = all.filter { it.id !in hidden }

    /** Eine Regel für eine gelöschte Kategorie gilt nicht mehr. */
    fun without(name: String) =
        copy(custom = custom - name, hidden = hidden - customId(name), rules = rules.filterValues { it != customId(name) })
}

fun customId(name: String) = "own:$name"

private val freeMail = setOf(
    "gmail.com", "googlemail.com", "icloud.com", "me.com", "mac.com", "outlook.com", "hotmail.com", "live.com", "yahoo.com",
    "gmx.de", "gmx.net", "gmx.at", "gmx.ch", "web.de", "t-online.de", "proton.me", "protonmail.com", "aol.com", "hotmail.es",
    "outlook.es", "yahoo.es", "mail.com", "posteo.de", "mailbox.org",
)

private fun domainOf(address: String) = address.substringAfterLast('@', "").lowercase()

/** Domain für eine Regel, oder null bei Anbietern, bei denen jeder eine Adresse haben kann. */
fun ruleDomain(address: String): String? = domainOf(address).takeIf { '.' in it && it !in freeMail }

private fun ruleFor(address: String, rules: Map<String, String>): String? {
    val lower = address.lowercase()
    rules[lower]?.let { return it }
    // Eine Regel für firma.de gilt auch für mail.firma.de.
    var domain = domainOf(lower)
    while ('.' in domain) {
        rules["@$domain"]?.let { return it }
        domain = domain.substringAfter('.')
    }
    return null
}

// Kein \b: das versteht Umlaute je nach Java-Version verschieden.
private fun words(vararg parts: String) = Regex("(?<!\\p{L})(?:${parts.joinToString("|")})")

private val bills = words(
    "invoice", "receipt", "payment (?:received|due|confirm|remind|failed)", "your (?:bill|statement)\\b", "billing statement", "amount due",
    "\\p{L}*(?<!be)rechnung", "mahnung", "quittung", "zahlungs(?:erinnerung|bestätigung|eingang|aufforderung)", "kontoauszug", "lastschrift",
    "factura", "recibo", "comprobante", "pago (?:recibido|pendiente|realizado|confirmado|vencido)", "vencimiento", "extracto de cuenta",
)
private val orders = words(
    "your order", "order (?:confirm|#|no|number|received)", "(?:has|have|was|been) shipped", "out for delivery", "delivered", "your (?:package|parcel)",
    "tracking number", "bestell", "deine sendung", "ihre sendung", "sendungs", "versandbestätigung", "paket", "zugestellt", "lieferung",
    "tu pedido", "su pedido", "pedido", "tu compra", "su compra", "envío", "entregado", "en camino",
)
private val security = words(
    "(?:verification|security|login|sign-in|confirmation|one-time) code", "code is", "verify your", "security alert", "new (?:sign-in|login)",
    "password", "two-factor", "2fa", "passwort", "bestätigungscode", "sicherheits", "neue anmeldung", "anmeldecode", "einmalcode",
    "código de", "contraseña", "inicio de sesión", "alerta de seguridad", "verifica tu",
)

private val automatic = Regex("(?i)^(?:no-?reply|do-?not-?reply|notifications?|alerts?|mailer-daemon|postmaster|automated|auto)(?:[+._-].*)?$|.*(?:no-?reply|notification).*")
private val notifying = Regex("(?i)^(?:notifications?|alerts?|mailer-daemon|postmaster)(?:[+._-].*)?$")
private val office = Regex(
    "(?i)^(?:info|service|support|orders?|shop|store|sales|billing|invoices?|rechnung(?:en)?|kundenservice|bestellung(?:en)?|versand|shipping|" +
        "shipment|delivery|tracking|news|newsletter|team|hello|hola|accounts?|security|login|pedidos|ventas|facturacion|auto-confirm)(?:[+._-].*)?$",
)

private fun isSchool(domain: String): Boolean {
    val labels = domain.split('.')
    return "edu" in labels || (labels.size > 2 && labels[labels.size - 2] == "ac") || labels.any { it.startsWith("uni-") }
}

/**
 * Bestimmt die Kategorie. Eigene Zuordnungen gewinnen immer. Danach zählen Betreff und Kopfzeilen, nie der Text der Mail.
 * Bestellungen und Konten nur bei automatischen Absendern: Schreibt ein Mensch über ein Paket, bleibt es persönlich.
 */
fun topicOf(mail: MailHeader, settings: TopicSettings): String {
    ruleFor(mail.fromAddress, settings.rules)?.let { return it }
    val local = mail.fromAddress.substringBefore('@')
    val subject = mail.subject.lowercase()
    val list = !mail.listInfo.isNullOrEmpty()
    val machine = list || automatic.matches(local) || office.matches(local)
    return when {
        machine && security.containsMatchIn(subject) -> "accounts"
        bills.containsMatchIn(subject) -> "bills"
        machine && orders.containsMatchIn(subject) -> "orders"
        isSchool(domainOf(mail.fromAddress)) -> "school"
        notifying.matches(local) -> "updates"
        list -> "newsletters"
        automatic.matches(local) -> "updates"
        else -> "personal"
    }
}

/** Wege, eine Mailingliste zu verlassen, wie sie der Absender in den Kopfzeilen angibt. */
data class Unsubscribe(val oneClick: Boolean, val web: String?, val mail: String?)

/** Kurzform der Kopfzeilen zum Speichern. Leer: keine Mailingliste. */
fun listInfoOf(unsubscribe: String?, post: String?, listId: String?): String {
    val links = Regex("<([^<>]+)>").findAll(unsubscribe.orEmpty()).map { it.groupValues[1].filterNot(Char::isWhitespace) }
        .filter { it.startsWith("https://", true) || it.startsWith("mailto:", true) }.filter { it.length < 2000 }.toList()
    if (links.isEmpty() && unsubscribe.isNullOrBlank() && listId.isNullOrBlank()) return ""
    val oneClick = post.orEmpty().filterNot(Char::isWhitespace).equals("List-Unsubscribe=One-Click", ignoreCase = true)
    return (listOf(if (oneClick) "1" else "0") + links).joinToString(" ")
}

fun unsubscribeOf(listInfo: String?): Unsubscribe? {
    val parts = listInfo.orEmpty().split(' ')
    val web = parts.drop(1).firstOrNull { it.startsWith("https://", true) }
    val mail = parts.drop(1).firstOrNull { it.startsWith("mailto:", true) }
    return if (web == null && mail == null) null else Unsubscribe(parts[0] == "1" && web != null, web, mail)
}

/** Baut aus einem mailto-Link die Abmeldung. Es zählt nur ein einziger Empfänger. */
fun unsubscribeDraft(accountId: String, mailto: String): Draft? {
    fun decode(text: String) = runCatching { java.net.URLDecoder.decode(text.replace("+", "%2B"), "UTF-8") }.getOrDefault("")
    val address = decode(mailto.substringAfter(':').substringBefore('?')).trim()
    if (address.count { it == '@' } != 1 || address.any { it.isWhitespace() || it in ",;<>\"" }) return null
    val fields = mailto.substringAfter('?', "").split('&').associate {
        it.substringBefore('=').lowercase() to decode(it.substringAfter('=', ""))
    }
    val subject = fields["subject"].orEmpty().replace(Regex("[\\r\\n]+"), " ").ifBlank { "Unsubscribe" }
    return Draft(accountId, to = address, subject = subject, text = fields["body"].orEmpty().ifBlank { "Unsubscribe" }, sign = false)
}
