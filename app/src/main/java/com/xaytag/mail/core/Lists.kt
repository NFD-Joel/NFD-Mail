package com.xaytag.mail.core

data class ListKey(val accountId: String, val category: Category)

typealias MailLists = Map<ListKey, List<MailHeader>>

/** Mails einer Kategorie. Ungelesene kommen auch aus dem Posteingang und sind damit sofort da. */
fun mailsFor(lists: MailLists, key: ListKey): List<MailHeader> {
    val own = lists[key].orEmpty()
    if (key.category != Category.UNREAD) return own
    val inbox = lists[key.copy(category = Category.INBOX)].orEmpty()
    // Gilt eine Mail in einer der beiden Listen als gelesen, gehört sie nicht hierher.
    val read = (own + inbox).filter { it.read }.map { it.key }.toSet()
    return (own + inbox).distinctBy { it.key }.filter { it.key !in read }
}

/**
 * Übernimmt eine frisch geladene Liste und gleicht den Gelesen-Status mit anderen Listen desselben Ordners ab.
 * [complete] heißt: der Server hat alle Treffer geliefert, nicht nur die neuesten.
 */
fun mergeLoaded(lists: MailLists, key: ListKey, mails: List<MailHeader>, complete: Boolean): MailLists {
    val fresh = mails.associateBy { it.key }
    return lists.mapValues { (other, list) ->
        if (other == key || other.accountId != key.accountId || other.category.box != key.category.box) return@mapValues list
        list.map { mail ->
            val match = fresh[mail.key]
            when {
                match != null -> mail.copy(read = match.read)
                // Nicht mehr unter den Ungelesenen: wurde auf einem anderen Gerät gelesen.
                key.category == Category.UNREAD && complete -> mail.copy(read = true)
                else -> mail
            }
        }
    } + (key to mails)
}

/** Merkt sich eigene Änderungen, damit eine ältere Serverantwort sie nicht überschreibt. */
class ReadChanges {
    private class Change(val read: Boolean, var doneAt: Long?)

    private val changes = mutableMapOf<String, Change>()

    fun begin(key: String, read: Boolean) { changes[key] = Change(read, null) }
    fun done(key: String, now: Long) { changes[key]?.doneAt = now }
    fun failed(key: String) { changes.remove(key) }

    fun apply(mails: List<MailHeader>, loadStartedAt: Long): List<MailHeader> = mails.map { mail ->
        val change = changes[mail.key]
        if (change != null && (change.doneAt ?: Long.MAX_VALUE) >= loadStartedAt) mail.copy(read = change.read) else mail
    }
}
