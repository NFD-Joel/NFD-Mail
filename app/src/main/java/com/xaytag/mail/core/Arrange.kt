package com.xaytag.mail.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class SortMode(val label: String) {
    DATE("By date"),
    UNREAD("Unread first"),
    SENDER("By sender"),
    ACCOUNT("By account"),
    TOPIC("By category"),
}

data class Section(val id: String, val title: String, val mails: List<MailHeader>) {
    val unread: Int get() = mails.count { !it.read }
}

/** Hier wird festgelegt, wie der Posteingang sortiert und gruppiert ist. */
fun arrange(
    mails: List<MailHeader>,
    mode: SortMode,
    accounts: List<Account>,
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    topics: TopicSettings = TopicSettings(),
): List<Section> {
    val sorted = mails.sortedByDescending { it.dateMillis }
    return when (mode) {
        SortMode.DATE -> sorted
            .groupBy { dayLabel(Instant.ofEpochMilli(it.dateMillis).atZone(zone).toLocalDate(), today) }
            .map { (label, list) -> Section("d:$label", label, list) }

        SortMode.UNREAD -> listOf(
            Section("u:0", "Unread", sorted.filter { !it.read }),
            Section("u:1", "Read", sorted.filter { it.read }),
        ).filter { it.mails.isNotEmpty() }

        // groupBy behält die Reihenfolge: Absender mit der neuesten Mail stehen oben.
        SortMode.SENDER -> sorted
            .groupBy { it.personAddress.lowercase() }
            .map { (address, list) ->
                Section("s:$address", list.first().person, list)
            }

        SortMode.ACCOUNT -> accounts.mapNotNull { account ->
            sorted.filter { it.accountId == account.id }
                .takeIf { it.isNotEmpty() }
                ?.let { Section("a:${account.id}", account.email, it) }
        }

        SortMode.TOPIC -> {
            val groups = sorted.groupBy { topicOf(it, topics) }
            val shown = topics.shown.mapNotNull { topic -> groups[topic.id]?.let { Section("t:${topic.id}", topic.name, it) } }
            val rest = sorted.filter { mail -> shown.none { mail in it.mails } }
            shown + listOf(Section("t:", "Other", rest)).filter { it.mails.isNotEmpty() }
        }
    }
}

private fun dayLabel(day: LocalDate, today: LocalDate): String = when {
    !day.isBefore(today) -> "Today"
    day == today.minusDays(1) -> "Yesterday"
    day.isAfter(today.minusDays(7)) -> "Last 7 days"
    day.isAfter(today.minusDays(30)) -> "Last 30 days"
    else -> "Older"
}

fun replySubject(subject: String): String =
    if (Regex("^(re|aw)\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(subject.trim())) subject else "Re: $subject"

fun quote(text: String, from: String): String =
    "\n\n$from wrote:\n" + text.trim().lines().joinToString("\n") { "> $it" }

private val entities = mapOf(
    "nbsp" to " ", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "auml" to "ä", "ouml" to "ö", "uuml" to "ü",
    "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß", "aacute" to "á", "eacute" to "é", "iacute" to "í",
    "oacute" to "ó", "uacute" to "ú", "ntilde" to "ñ", "euro" to "€", "copy" to "©", "ndash" to "–", "mdash" to "—",
    "hellip" to "…", "rsquo" to "’", "lsquo" to "‘", "rdquo" to "”", "ldquo" to "“", "bdquo" to "„", "zwnj" to "", "amp" to "&",
)

private fun decodeEntity(match: MatchResult): String {
    val name = match.groupValues[1]
    val code = when {
        name.startsWith("#x", ignoreCase = true) -> name.drop(2).toIntOrNull(16)
        name.startsWith("#") -> name.drop(1).toIntOrNull()
        else -> return entities[name] ?: match.value
    }
    return if (code != null && code > 0 && Character.isValidCodePoint(code)) String(Character.toChars(code)) else ""
}

/** Grobe Textfassung einer HTML-Mail, für Zitate und die Vorschau. */
fun htmlToText(html: String): String = html
    .replace(Regex("(?s)<!--.*?-->"), "")
    .replace(Regex("(?is)<(style|script|head)\\b.*?</\\1>"), "")
    .replace(Regex("(?i)<br\\s*/?>|</?(p|div|tr|li|h[1-6])\\b[^>]*>"), "\n")
    .replace(Regex("(?s)<[^>]+>"), "")
    .replace(Regex("&(#?\\w+);"), ::decodeEntity)
    .replace(Regex("[ \\t]+"), " ")
    .replace(Regex("\\n\\s*\\n\\s*\\n+"), "\n\n")
    .trim()
