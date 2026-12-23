package com.xaytag.mail.core

/** Jemand, mit dem man schon geschrieben hat. Wer öfter vorkommt, steht weiter oben. */
data class Contact(val name: String, val address: String, val score: Int)

private val machines = Regex("(?i)^(no-?reply|do-?not-?reply|mailer-daemon|postmaster|bounce|notifications?)\\b.*")

/**
 * Sammelt Adressen aus geladenen Mails und [remembered], den bisherigen Empfängern. An wen man selbst geschrieben hat,
 * zählt mehr als wer einem schreibt. Absender, die keine Antworten annehmen, bleiben draußen.
 */
fun contactsFrom(mails: Collection<MailHeader>, remembered: List<Contact>, own: Set<String>): List<Contact> {
    val mine = own.map { it.lowercase() }.toSet()
    val seen = mails.distinctBy { it.key }.mapNotNull { mail ->
        when (mail.box) {
            Box.SENT -> Contact(mail.toName, mail.toAddress, 3)
            Box.INBOX, Box.ARCHIVE -> Contact(mail.fromName, mail.fromAddress, 1).takeUnless { machines.matches(it.address) }
            else -> null
        }
    }
    return (remembered + seen).filter { '@' in it.address && it.address.lowercase() !in mine }
        .groupBy { it.address.lowercase() }
        .map { (_, same) ->
            Contact(same.firstOrNull { it.name.isNotBlank() && '@' !in it.name }?.name.orEmpty(), same.first().address, same.sumOf { it.score })
        }
        .sortedByDescending { it.score }
}

/** Beginn der Adresse, die gerade getippt wird. Kommas in Anführungszeichen gehören zum Namen. */
private fun lastStart(field: String): Int {
    var quoted = false
    var start = 0
    field.forEachIndexed { i, c ->
        if (c == '"' && (i == 0 || field[i - 1] != '\\')) quoted = !quoted
        if (c == ',' && !quoted) start = i + 1
    }
    return start
}

/** Vorschläge für das, was am Ende des Feldes steht. Gesucht wird am Anfang von Wörtern in Name und Adresse. */
fun suggest(field: String, contacts: List<Contact>, limit: Int = 4): List<Contact> {
    val start = lastStart(field)
    val typed = field.substring(start).trim().trimStart('"').lowercase()
    if (typed.length < 2 || '<' in typed) return emptyList()
    val taken = field.substring(0, start).lowercase()
    return contacts.filter { contact ->
        val address = contact.address.lowercase()
        address != typed && address !in taken &&
            (address.startsWith(typed) || (contact.name.lowercase() + " " + address).split(' ', '.', '-', '_', '@')
                .any { it.startsWith(typed) } || contact.name.lowercase().startsWith(typed))
    }.take(limit)
}

/** Setzt den Vorschlag ein und macht Platz für die nächste Adresse. */
fun complete(field: String, contact: Contact): String {
    val before = field.substring(0, lastStart(field)).trimEnd()
    return (if (before.isEmpty()) "" else "$before ") + format(contact) + ", "
}

private fun format(contact: Contact): String {
    if (contact.name.isBlank()) return contact.address
    val plain = contact.name.all { it.isLetterOrDigit() || it == ' ' || it == '-' }
    val name = if (plain) contact.name else "\"" + contact.name.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    return "$name <${contact.address}>"
}

/** Ohne das Komma, das nach einem Vorschlag am Ende stehen bleibt. */
fun tidyRecipients(draft: Draft): Draft {
    fun tidy(field: String) = field.trim().trimEnd(',', ' ')
    return draft.copy(to = tidy(draft.to), cc = tidy(draft.cc), bcc = tidy(draft.bcc))
}

private val quoteStart = Regex("(?m)^(?:.+ wrote:\\n>|-{5,} Forwarded message -{5,}$)")

/** Setzt die Signatur unter das Geschriebene und vor die zitierte Mail. */
fun withSignature(text: String, signature: String): String {
    val block = signature.trim()
    if (block.isEmpty()) return text
    val quote = quoteStart.find(text)?.range?.first ?: return text.trimEnd() + "\n\n" + block
    val above = text.substring(0, quote).trimEnd()
    val rest = text.substring(quote)
    // Wer unter dem Zitat antwortet, will die Signatur auch dort haben.
    val answersBelow = above.isBlank() && !rest.startsWith("-") && rest.trimEnd().lines().last().let { !it.startsWith(">") }
    return if (answersBelow) text.trimEnd() + "\n\n" + block else "$above\n\n$block\n\n$rest"
}
