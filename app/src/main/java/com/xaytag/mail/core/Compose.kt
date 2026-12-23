package com.xaytag.mail.core

data class Attachment(val index: Int, val name: String, val mimeType: String, val size: Long)

/** Datei, die mitgeschickt wird. Liegt als Kopie im privaten Speicher der App. */
data class DraftFile(
    /** Leer, solange der Anhang noch aus [source] geholt werden muss. */
    val path: String,
    val name: String,
    val mimeType: String,
    val size: Long,
    val source: FileSource? = null,
)

/** Anhang einer Mail auf dem Server. */
data class FileSource(val mail: MailHeader, val index: Int)

/** Anhänge der Mail zum Mitschicken, ohne sie vorher herunterzuladen. */
fun filesFrom(mail: MailHeader, body: MailBody): List<DraftFile> =
    body.attachments.map { DraftFile("", it.name, it.mimeType, it.size, FileSource(mail, it.index)) }

private val imageEndings = setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "bmp")

/** Bilder, die Android selbst anzeigen kann. */
fun isImage(attachment: Attachment): Boolean {
    val ending = attachment.name.substringAfterLast('.', "").lowercase()
    return ending in imageEndings ||
        (ending.isEmpty() && attachment.mimeType.startsWith("image/") && "svg" !in attachment.mimeType)
}

data class Draft(
    val accountId: String,
    val to: String = "",
    val cc: String = "",
    val bcc: String = "",
    val subject: String = "",
    val text: String = "",
    val inReplyTo: String? = null,
    val references: String? = null,
    val files: List<DraftFile> = emptyList(),
    /** Entwurf auf dem Server, den dieser hier ersetzt. */
    val replaces: MailHeader? = null,
    /** Kennung der Sicherung auf dem Handy. */
    val id: String = "",
    /** Ob beim Senden die Signatur des Kontos dazukommt. */
    val sign: Boolean = true,
)

private fun original(body: MailBody): String = body.text ?: body.html?.let(::htmlToText).orEmpty()

/** [own] sind die eigenen Adressen. Sie fallen bei "Allen antworten" aus dem Cc heraus. */
fun replyDraft(mail: MailHeader, body: MailBody, own: Set<String>, all: Boolean): Draft {
    val skip = (own + body.replyTo).map { it.lowercase() }.toSet()
    return Draft(
        accountId = mail.accountId,
        to = body.replyTo,
        cc = if (all) (body.toAll + body.ccAll).filter { it.lowercase() !in skip }.distinctBy { it.lowercase() }.joinToString(", ")
        else "",
        subject = replySubject(mail.subject),
        text = quote(original(body), mail.fromName.ifBlank { mail.fromAddress }),
        inReplyTo = body.messageId,
        references = body.references,
    )
}

fun forwardDraft(mail: MailHeader, body: MailBody, date: String, files: List<DraftFile>) = Draft(
    accountId = mail.accountId,
    subject = if (Regex("^(fwd?|wg)\\s*:", RegexOption.IGNORE_CASE).containsMatchIn(mail.subject.trim())) mail.subject
    else "Fwd: ${mail.subject}",
    text = buildString {
        append("\n\n---------- Forwarded message ----------\n")
        append("From: ${mail.fromName} <${mail.fromAddress}>\n".replace(":  <", ": <"))
        append("Date: $date\nSubject: ${mail.subject}\nTo: ${body.to}\n\n")
        append(original(body))
    },
    files = files,
)

/** Öffnet einen Entwurf vom Server wieder zum Bearbeiten. */
fun continueDraft(mail: MailHeader, body: MailBody, files: List<DraftFile>) = Draft(
    accountId = mail.accountId,
    to = body.to,
    cc = body.cc,
    bcc = body.bcc,
    subject = mail.subject,
    text = original(body),
    inReplyTo = body.inReplyTo,
    references = body.references,
    files = files,
    replaces = mail,
)

/** References-Kopfzeile ohne Doppelte. */
fun referencesFor(draft: Draft): String? =
    (draft.references.orEmpty().split(Regex("\\s+")) + draft.inReplyTo.orEmpty())
        .filter { it.isNotBlank() }.distinct().joinToString(" ").ifBlank { null }

/** Macht aus einem fremden Dateinamen einen, der keinen Pfad und keine Steuerzeichen enthält. */
fun safeFileName(raw: String): String {
    val clean = raw.map { if (it < ' ' || it in "/\\:*?\"<>|" || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069') '_' else it }
        .joinToString("").trim().trimStart('.')
    if (clean.isBlank()) return "attachment"
    if (clean.length <= 100) return clean
    val extension = clean.substringAfterLast('.', "").take(10)
    return clean.take(85) + if (extension.isEmpty()) "" else ".$extension"
}

fun formatSize(bytes: Long): String = when {
    bytes < 0 -> ""
    bytes < 1000 -> "$bytes B"
    bytes < 1_000_000 -> "${(bytes + 500) / 1000} KB"
    else -> "${bytes / 1_000_000}.${bytes / 100_000 % 10} MB"
}
