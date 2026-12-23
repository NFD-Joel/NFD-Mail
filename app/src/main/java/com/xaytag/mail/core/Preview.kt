package com.xaytag.mail.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Was die Liste außer der Kopfzeile zeigt. */
data class Preview(val text: String, val files: List<Attachment>)

enum class ThemeMode(val label: String) { SYSTEM("Same as phone"), LIGHT("Light"), DARK("Dark") }

private val invisible = Regex("[\\u00AD\\u034F\\u061C\\u200B-\\u200F\\u2060-\\u2064\\uFEFF]")

/** Anfang der Mail in einer Zeile, ohne Zitate, Links und unsichtbare Füllzeichen aus Newslettern. */
fun previewOf(body: MailBody): Preview {
    val source = body.text?.takeIf { it.isNotBlank() } ?: body.html?.take(200_000)?.let(::htmlToText).orEmpty()
    val text = source.take(20_000).lineSequence()
        .filterNot { it.trimStart().startsWith(">") }
        .joinToString(" ")
        .replace(Regex("[<\\[(]?https?://\\S+"), " ")
        .replace(invisible, "")
        .replace(Regex("[\\s\\u00A0\\u2007]+"), " ")
        .trim().take(160)
    // Dokumente vor Bildern: Logos aus Signaturen sind selten das, was man sucht.
    return Preview(text, body.attachments.sortedBy { isImage(it) })
}

/** Ein oder zwei Buchstaben für den Kreis neben der Mail. */
fun initials(name: String): String {
    val words = name.substringBefore('@').split(Regex("[\\s._-]+"))
        .mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].uppercase()
        else -> words.first().uppercase() + words.last().uppercase()
    }
}

/** Dieselbe Adresse bekommt immer dieselbe Farbe. */
fun colorIndex(address: String, count: Int): Int = Math.floorMod(address.lowercase().hashCode(), count)

/** Sucht in den schon geladenen Mails. Alle Wörter müssen vorkommen. */
fun matches(mail: MailHeader, preview: Preview?, query: String): Boolean {
    val text = listOf(
        mail.fromName, mail.fromAddress, mail.toName, mail.toAddress, mail.subject, preview?.text.orEmpty(),
        preview?.files.orEmpty().joinToString(" ") { it.name },
    ).joinToString("\n")
    return query.trim().split(Regex("\\s+")).all { text.contains(it, ignoreCase = true) }
}

/** Uhrzeit für heute, sonst das Datum. */
fun shortDate(millis: Long): String {
    val date = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val today = LocalDate.now()
    val pattern = when {
        date.toLocalDate() == today -> "HH:mm"
        date.year == today.year -> "d MMM"
        else -> "d MMM yyyy"
    }
    return date.format(DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH))
}
