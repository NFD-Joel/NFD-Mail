package com.xaytag.mail.data

import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Attachment
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Contact
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.Server
import com.xaytag.mail.core.referencesFor
import com.xaytag.mail.core.safeFileName
import java.io.File
import java.util.Date
import java.util.UUID
import javax.activation.CommandMap
import javax.activation.MailcapCommandMap
import javax.mail.Message
import javax.mail.Multipart
import javax.mail.Part
import javax.mail.Session
import javax.mail.internet.AddressException
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.internet.MimeUtility

/** Setzt Mails zusammen und zerlegt sie. Braucht weder Netz noch Android und ist deshalb gut testbar. */
object MailFormat {
    fun prepare() {
        // Android findet die Mailcap-Datei der Bibliothek nicht immer, also fest eintragen.
        val map = MailcapCommandMap()
        map.addMailcap("text/plain;; x-java-content-handler=com.sun.mail.handlers.text_plain")
        map.addMailcap("text/html;; x-java-content-handler=com.sun.mail.handlers.text_html")
        map.addMailcap("text/xml;; x-java-content-handler=com.sun.mail.handlers.text_xml")
        map.addMailcap("multipart/*;; x-java-content-handler=com.sun.mail.handlers.multipart_mixed")
        map.addMailcap("message/rfc822;; x-java-content-handler=com.sun.mail.handlers.message_rfc822")
        CommandMap.setDefaultCommandMap(map)
    }

    fun read(message: MimeMessage, mail: MailHeader): MailBody {
        val content = collect(message)
        val draft = mail.box == Box.DRAFTS
        return MailBody(
            html = content.html,
            text = content.text,
            attachments = content.attachments.mapIndexed { i, (part, name) ->
                // Die Größe auf dem Server ist die kodierte, bei Base64 ein Drittel mehr als die echte.
                val size = runCatching { part.size.toLong() * 3 / 4 }.getOrDefault(-1)
                val type = runCatching { part.contentType.substringBefore(';').trim().lowercase() }.getOrNull()
                Attachment(i, name, type?.ifBlank { null } ?: "application/octet-stream", size)
            },
            to = field(message, Message.RecipientType.TO, draft),
            cc = field(message, Message.RecipientType.CC, draft),
            bcc = field(message, Message.RecipientType.BCC, draft),
            toAll = addresses(message, Message.RecipientType.TO).mapNotNull { it.address },
            ccAll = addresses(message, Message.RecipientType.CC).mapNotNull { it.address },
            replyTo = if (mail.box == Box.SENT) mail.toAddress
            else runCatching { (message.replyTo?.firstOrNull() as? InternetAddress)?.address }.getOrNull() ?: mail.fromAddress,
            messageId = message.messageID,
            inReplyTo = message.getHeader("In-Reply-To", " "),
            references = message.getHeader("References", " ")?.let(MimeUtility::unfold),
        )
    }

    private fun addresses(message: MimeMessage, type: Message.RecipientType): List<InternetAddress> =
        runCatching { message.getRecipients(type)?.filterIsInstance<InternetAddress>() }.getOrNull().orEmpty()

    /**
     * Bei Entwürfen zählt die Kopfzeile selbst: Server ergänzen unfertige Adressen sonst eigenmächtig.
     * Bei anderen Mails reicht die Übersicht, die schon geladen ist. Jede Kopfzeile wäre eine eigene Anfrage.
     */
    private fun field(message: MimeMessage, type: Message.RecipientType, draft: Boolean): String {
        if (!draft) return addresses(message, type).joinToString(", ") { it.toUnicodeString() }
        val header = message.getHeader(type.toString(), ", ")?.let(MimeUtility::unfold) ?: return ""
        return runCatching { InternetAddress.parse(header, true).joinToString(", ") { it.toUnicodeString() } }
            .getOrElse { readable(header) }
    }

    fun build(session: Session, account: Account, draft: Draft, strict: Boolean): MimeMessage {
        val message = PrivateMessage(session, account.email.substringAfter('@'))
        message.setFrom(InternetAddress(account.email, account.name.ifBlank { null }, "UTF-8"))
        fun recipients(type: Message.RecipientType, value: String) {
            if (value.isBlank()) return
            try {
                val parsed = InternetAddress.parse(value, true)
                // Die Bibliothek übernimmt Umlaute in Namen sonst unkodiert, sie kämen verstümmelt an.
                parsed.forEach { address -> address.personal?.let { address.setPersonal(it, "UTF-8") } }
                message.setRecipients(type, parsed)
            } catch (e: AddressException) {
                if (strict) throw e
                val line = value.map { if (it < ' ') ' ' else it }.joinToString("")
                message.setHeader(type.toString(), MimeUtility.encodeText(line, "UTF-8", null))
            }
        }
        recipients(Message.RecipientType.TO, draft.to)
        recipients(Message.RecipientType.CC, draft.cc)
        // Bcc steht nur in der eigenen Kopie. Beim Senden lässt die Bibliothek diese Zeile weg.
        recipients(Message.RecipientType.BCC, draft.bcc)
        message.setSubject(draft.subject, "UTF-8")
        if (draft.files.isEmpty()) {
            message.setText(draft.text, "UTF-8")
        } else {
            val multipart = MimeMultipart("mixed")
            multipart.addBodyPart(MimeBodyPart().apply { setText(draft.text, "UTF-8") })
            draft.files.forEach { file ->
                multipart.addBodyPart(MimeBodyPart().apply {
                    attachFile(File(file.path), file.mimeType, "base64")
                    fileName = file.name
                })
            }
            message.setContent(multipart)
        }
        message.sentDate = Date()
        draft.inReplyTo?.let { message.setHeader("In-Reply-To", it) }
        referencesFor(draft)?.let { message.setHeader("References", MimeUtility.fold(12, it)) }
        message.saveChanges()
        return message
    }

    class Content {
        var html: String? = null
        var text: String? = null
        val attachments = mutableListOf<Pair<Part, String>>()
    }

    fun collect(part: Part): Content = Content().also { collect(part, it, texts = true) }

    /** Nur die Anhänge suchen, ohne die Texte vom Server zu laden. */
    fun structure(part: Part): Content = Content().also { collect(part, it, texts = false) }

    fun recipients(draft: Draft): List<Contact> = listOf(draft.to, draft.cc, draft.bcc)
        .flatMap { InternetAddress.parse(it, true).toList() }
        .map { Contact(it.personal.orEmpty(), it.address, 3) }

    /** Meldet ungültige Empfänger, bevor irgendetwas gesendet wird. */
    fun checkRecipients(draft: Draft) = listOf(draft.to, draft.cc, draft.bcc).forEach { InternetAddress.parse(it, true) }

    private fun collect(part: Part, out: Content, texts: Boolean) {
        val fileName = part.fileName
        when {
            fileName != null || Part.ATTACHMENT.equals(part.disposition, ignoreCase = true) ->
                out.attachments += part to safeFileName(fileName?.let(::readable) ?: "Unnamed")
            part.isMimeType("text/html") -> if (texts && out.html == null) out.html = textOf(part)
            part.isMimeType("text/*") -> if (texts && out.text == null) out.text = textOf(part)
            part.isMimeType("multipart/*") -> {
                val multipart = part.content as Multipart
                for (i in 0 until multipart.count) collect(multipart.getBodyPart(i), out, texts)
            }
            part.isMimeType("message/rfc822") -> out.attachments += part to "Forwarded mail.eml"
        }
    }

    /** Fällt bei unbekanntem Zeichensatz auf UTF-8 zurück, statt die Mail gar nicht zu zeigen. */
    private fun textOf(part: Part): String =
        runCatching { part.content as String }.getOrElse { part.inputStream.use { s -> s.readBytes().toString(Charsets.UTF_8) } }

    private fun readable(value: String): String = runCatching { MimeUtility.decodeText(value) }.getOrDefault(value)

    /** Verhindert, dass Gerätename oder lokale IP in der Message-ID landen. */
    private class PrivateMessage(session: Session, private val domain: String) : MimeMessage(session) {
        override fun updateMessageID() = setHeader("Message-ID", "<${UUID.randomUUID()}@$domain>")
    }
}
