package com.xaytag.mail.core

/**
 * Eine Zeile der Liste. [mails] sind die Mails der Unterhaltung im selben Ordner, auf sie wirken Wischen und Auswahl.
 * [size] zählt auch gesendete und archivierte Antworten mit.
 */
data class MailGroup(val head: MailHeader, val mails: List<MailHeader>, val size: Int)

/** Welche Kopie zählt, wenn dieselbe Mail in mehreren Ordnern liegt (bei Gmail ist das der Normalfall). */
private val preference = listOf(Box.INBOX, Box.SENT, Box.ARCHIVE, Box.DRAFTS, Box.SPAM, Box.TRASH)

fun withoutCopies(mails: List<MailHeader>): List<MailHeader> = mails.distinctBy { it.key }
    .groupBy { if (it.messageId.isNullOrEmpty()) it.key else "${it.accountId} ${it.messageId}" }
    .values.map { copies -> copies.minBy { preference.indexOf(it.box) } }

/**
 * Ordnet jeder Mail ihre Unterhaltung zu, die älteste zuerst. Zusammen gehört nur, was sich über die Kennungen in den
 * Kopfzeilen aufeinander bezieht. Gleiche Betreffs allein reichen nicht, sonst landen fremde Mails in einem Topf.
 */
fun conversations(mails: List<MailHeader>): Map<String, List<MailHeader>> {
    val parent = HashMap<String, String>()
    fun root(id: String): String {
        var current = id
        while (true) {
            val next = parent.getOrPut(current) { current }
            if (next == current) return current
            parent[current] = parent.getValue(next)
            current = next
        }
    }
    fun ids(mail: MailHeader) =
        (listOf(mail.messageId.orEmpty()) + mail.references).filter { it.isNotEmpty() }.map { "${mail.accountId} $it" }
            .ifEmpty { listOf(mail.key) }
    mails.forEach { mail -> ids(mail).zipWithNext { a, b -> parent[root(a)] = root(b) } }
    return mails.groupBy { root(ids(it).first()) }.values.flatMap { group ->
        val ordered = withoutCopies(group).sortedBy { it.dateMillis }
        group.map { it.key to ordered }
    }.toMap()
}

/** Fasst die sichtbaren Mails zu Unterhaltungen zusammen. [threads] kommt aus [conversations]. */
fun groupMails(visible: List<MailHeader>, threads: Map<String, List<MailHeader>>): List<MailGroup> = visible
    .groupBy { mail -> mail.box to (threads[mail.key]?.firstOrNull()?.key ?: mail.key) }
    .values.map { shown ->
        val newest = shown.maxBy { it.dateMillis }
        val thread = threads[newest.key].orEmpty()
        // Unter "Unread" sind schon gelesene Mails der Unterhaltung nicht sichtbar, gehören beim Verschieben aber dazu.
        val here = (shown + thread.filter { it.box == newest.box }).distinctBy { it.key }.sortedBy { it.dateMillis }
        MailGroup(newest.copy(read = shown.all { it.read }), here, maxOf(thread.size, here.size))
    }

/** Mail, mit der man in einer Unterhaltung anfängt: die älteste ungelesene, sonst die neueste. */
fun startOf(group: MailGroup): MailHeader = group.mails.firstOrNull { !it.read } ?: group.mails.last()

/** Kennungen aus References und In-Reply-To. Sehr lange Ketten werden in der Mitte gekürzt. */
fun referenceIds(references: String?, inReplyTo: String?): List<String> {
    val all = Regex("<[^<>\\s]+>").findAll(references.orEmpty() + " " + inReplyTo.orEmpty()).map { it.value }.distinct().toList()
    return if (all.size <= 12) all else all.take(2) + all.takeLast(10)
}
