package com.xaytag.mail.data

import android.content.Context
import com.xaytag.mail.core.Attachment
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Texte gelesener und vorgeladener Mails. Sie öffnen sich damit sofort und auch ohne Netz. */
class BodyCache(context: Context) {
    private val root = File(context.cacheDir, "bodies")

    private fun file(mail: MailHeader) =
        File(File(root, mail.accountId), UUID.nameUUIDFromBytes(mail.key.toByteArray()).toString())

    fun has(mail: MailHeader) = file(mail).exists()

    fun get(mail: MailHeader): MailBody? = runCatching {
        val o = JSONObject(file(mail).readText())
        fun text(name: String) = if (o.has(name)) o.getString(name) else null
        fun list(name: String) = o.getJSONArray(name).let { a -> (0 until a.length()).map { a.getString(it) } }
        val files = o.getJSONArray("files")
        MailBody(
            html = text("html"), text = text("text"),
            attachments = (0 until files.length()).map { files.getJSONObject(it) }.map {
                Attachment(it.getInt("index"), it.getString("name"), it.getString("mime"), it.getLong("size"))
            },
            to = o.getString("to"), cc = o.getString("cc"), bcc = o.getString("bcc"),
            toAll = list("toAll"), ccAll = list("ccAll"), replyTo = o.getString("replyTo"),
            messageId = text("messageId"), inReplyTo = text("inReplyTo"), references = text("references"),
        )
    }.getOrNull()

    fun put(mail: MailHeader, body: MailBody) {
        val files = JSONArray()
        body.attachments.forEach {
            files.put(JSONObject().put("index", it.index).put("name", it.name).put("mime", it.mimeType).put("size", it.size))
        }
        val o = JSONObject().put("files", files).put("to", body.to).put("cc", body.cc).put("bcc", body.bcc)
            .put("toAll", JSONArray(body.toAll)).put("ccAll", JSONArray(body.ccAll)).put("replyTo", body.replyTo)
        body.html?.let { o.put("html", it) }
        body.text?.let { o.put("text", it) }
        body.messageId?.let { o.put("messageId", it) }
        body.inReplyTo?.let { o.put("inReplyTo", it) }
        body.references?.let { o.put("references", it) }
        val target = file(mail)
        target.parentFile?.mkdirs()
        val temporary = File(target.path + "." + UUID.randomUUID())
        temporary.writeText(o.toString())
        temporary.renameTo(target)
    }

    fun clear(accountId: String) { File(root, accountId).deleteRecursively() }

    /** Behält nur die neuesten 300 pro Konto. */
    fun trim() = root.listFiles().orEmpty().forEach { folder ->
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(300).forEach { it.delete() }
    }
}
