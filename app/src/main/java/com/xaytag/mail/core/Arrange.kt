package com.xaytag.mail.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class SortMode(val label: String) {
    DATE("Nach Datum"),
    UNREAD("Ungelesene zuerst"),
    SENDER("Nach Absender"),
    ACCOUNT("Nach Konto"),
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
): List<Section> {
    val sorted = mails.sortedByDescending { it.dateMillis }
    return when (mode) {
        SortMode.DATE -> sorted
            .groupBy { dayLabel(Instant.ofEpochMilli(it.dateMillis).atZone(zone).toLocalDate(), today) }
            .map { (label, list) -> Section("d:$label", label, list) }

        SortMode.UNREAD -> listOf(
            Section("u:0", "Ungelesen", sorted.filter { !it.read }),
            Section("u:1", "Gelesen", sorted.filter { it.read }),
        ).filter { it.mails.isNotEmpty() }

        // groupBy behält die Reihenfolge: Absender mit der neuesten Mail stehen oben.
        SortMode.SENDER -> sorted
            .groupBy { it.fromAddress.lowercase() }
            .map { (address, list) ->
                Section("s:$address", list.first().fromName.ifBlank { address.ifBlank { "Unbekannt" } }, list)
            }

        SortMode.ACCOUNT -> accounts.mapNotNull { account ->
            sorted.filter { it.accountId == account.id }
                .takeIf { it.isNotEmpty() }
                ?.let { Section("a:${account.id}", account.email, it) }
        }
    }
}

private fun dayLabel(day: LocalDate, today: LocalDate): String = when {
    !day.isBefore(today) -> "Heute"
    day == today.minusDays(1) -> "Gestern"
    day.isAfter(today.minusDays(7)) -> "Letzte 7 Tage"
    day.isAfter(today.minusDays(30)) -> "Letzte 30 Tage"
    else -> "Älter"
}

fun replySubject(subject: String): String =
    if (Regex("^(re|aw)\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(subject.trim())) subject else "Re: $subject"

fun quote(text: String, from: String): String =
    "\n\n$from schrieb:\n" + text.trim().lines().joinToString("\n") { "> $it" }

/** Grobe Textfassung einer HTML-Mail, nur fürs Zitieren. */
fun htmlToText(html: String): String = html
    .replace(Regex("(?is)<(style|script|head)\\b.*?</\\1>"), "")
    .replace(Regex("(?i)<br\\s*/?>|</(p|div|tr|li|h[1-6])>"), "\n")
    .replace(Regex("(?s)<[^>]+>"), "")
    .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
    .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
    .replace(Regex("[ \\t]+"), " ")
    .replace(Regex("\\n\\s*\\n\\s*\\n+"), "\n\n")
    .trim()
