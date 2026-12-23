package com.xaytag.mail.data

import android.content.Context
import com.xaytag.mail.core.Attachment
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.Preview
import com.xaytag.mail.core.previewOf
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
            attachments = (0 until files.length()).map { attachment(files.getJSONObject(it)) },
            to = o.getString("to"), cc = o.getString("cc"), bcc = o.getString("bcc"),
            toAll = list("toAll"), ccAll = list("ccAll"), replyTo = o.getString("replyTo"),
            messageId = text("messageId"), inReplyTo = text("inReplyTo"), references = text("references"),
        )
    }.getOrNull()

    /** Kleine Datei neben dem Text, damit die Liste nicht jede Mail ganz lesen muss. */
    fun preview(mail: MailHeader): Preview? {
        val small = File(file(mail).path + ".preview")
        runCatching {
            val o = JSONObject(small.readText())
            val files = o.getJSONArray("files")
            return Preview(o.getString("text"), (0 until files.length()).map { attachment(files.getJSONObject(it)) })
        }
        return get(mail)?.let { body -> previewOf(body).also { savePreview(mail, it) } }
    }

    private fun savePreview(mail: MailHeader, preview: Preview) {
        val files = JSONArray().apply { preview.files.forEach { put(json(it)) } }
        write(File(file(mail).path + ".preview"), JSONObject().put("text", preview.text).put("files", files))
    }

    private fun json(a: Attachment) =
        JSONObject().put("index", a.index).put("name", a.name).put("mime", a.mimeType).put("size", a.size)

    private fun attachment(o: JSONObject) =
        Attachment(o.getInt("index"), o.getString("name"), o.getString("mime"), o.getLong("size"))

    private fun write(target: File, content: JSONObject) {
        target.parentFile?.mkdirs()
        val temporary = File(target.path + "." + UUID.randomUUID())
        temporary.writeText(content.toString())
        temporary.renameTo(target)
    }

    fun put(mail: MailHeader, body: MailBody) {
        val files = JSONArray()
        body.attachments.forEach { files.put(json(it)) }
        val o = JSONObject().put("files", files).put("to", body.to).put("cc", body.cc).put("bcc", body.bcc)
            .put("toAll", JSONArray(body.toAll)).put("ccAll", JSONArray(body.ccAll)).put("replyTo", body.replyTo)
        body.html?.let { o.put("html", it) }
        body.text?.let { o.put("text", it) }
        body.messageId?.let { o.put("messageId", it) }
        body.inReplyTo?.let { o.put("inReplyTo", it) }
        body.references?.let { o.put("references", it) }
        write(file(mail), o)
        savePreview(mail, previewOf(body))
    }

    fun clear(accountId: String) { File(root, accountId).deleteRecursively() }

    /** Behält nur die neuesten 300 pro Konto, je Text und Vorschau. */
    fun trim() = root.listFiles().orEmpty().forEach { folder ->
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(600).forEach { it.delete() }
    }
}
