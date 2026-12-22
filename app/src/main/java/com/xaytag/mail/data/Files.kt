package com.xaytag.mail.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.DraftFile
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.safeFileName
import java.io.File
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Sichert die Mail, an der man gerade schreibt, samt Anhängen. So übersteht sie auch einen Absturz. */
class Files(private val context: Context) {
    private val draftFile = File(context.filesDir, "draft.json")
    private val outbox = File(context.filesDir, "outbox")
    private val opened = File(context.cacheDir, "attachments")

    /** Leere Datei für einen Anhang, der nur angesehen oder gespeichert wird. */
    fun forOpening(name: String): File = create(opened, name)

    /** Leere Datei für einen Anhang, der mitgeschickt wird. */
    fun forSending(name: String): File = create(outbox, name)

    private fun create(root: File, name: String): File =
        File(File(root, UUID.randomUUID().toString()).apply { mkdirs() }, safeFileName(name))

    fun import(uri: Uri): DraftFile {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: "attachment"
        val target = forSending(name)
        (resolver.openInputStream(uri) ?: error("This file cannot be read")).use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        return DraftFile(target.path, target.name, resolver.getType(uri) ?: "application/octet-stream", target.length())
    }

    fun export(source: File, uri: Uri) {
        val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("This location cannot be written to")
        output.use { out -> source.inputStream().use { it.copyTo(out) } }
    }

    fun remove(file: DraftFile) {
        File(file.path).parentFile?.takeIf { it.parentFile == outbox }?.deleteRecursively()
    }

    fun clearOpened() { opened.deleteRecursively() }

    @Synchronized
    fun saveDraft(d: Draft) {
        val files = JSONArray()
        d.files.forEach {
            files.put(JSONObject().put("path", it.path).put("name", it.name).put("mime", it.mimeType).put("size", it.size))
        }
        val o = JSONObject().put("account", d.accountId).put("to", d.to).put("cc", d.cc).put("bcc", d.bcc)
            .put("subject", d.subject).put("text", d.text).put("files", files)
            .put("inReplyTo", d.inReplyTo.orEmpty()).put("references", d.references.orEmpty())
        d.replaces?.let { o.put("validity", it.uidValidity).put("uid", it.uid) }
        // Erst daneben schreiben, dann tauschen: ein Absturz mittendrin zerstört die alte Fassung nicht.
        val temporary = File(draftFile.path + ".tmp")
        temporary.writeText(o.toString())
        temporary.renameTo(draftFile)
    }

    @Synchronized
    fun loadDraft(): Draft? = runCatching {
        val o = JSONObject(draftFile.readText())
        val files = o.getJSONArray("files")
        val account = o.getString("account")
        Draft(
            accountId = account,
            to = o.getString("to"), cc = o.getString("cc"), bcc = o.getString("bcc"),
            subject = o.getString("subject"), text = o.getString("text"),
            inReplyTo = o.getString("inReplyTo").ifBlank { null },
            references = o.getString("references").ifBlank { null },
            files = (0 until files.length()).map { files.getJSONObject(it) }
                .map { DraftFile(it.getString("path"), it.getString("name"), it.getString("mime"), it.getLong("size")) }
                .filter { File(it.path).exists() },
            replaces = if (o.has("uid")) {
                MailHeader(account, o.getLong("validity"), o.getLong("uid"), "", "", "", 0, true, Box.DRAFTS)
            } else null,
        )
    }.getOrNull()

    @Synchronized
    fun clearDraft() {
        draftFile.delete()
        outbox.deleteRecursively()
    }
}
