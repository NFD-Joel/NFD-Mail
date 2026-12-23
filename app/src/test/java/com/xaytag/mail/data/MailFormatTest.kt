package com.xaytag.mail.data

import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.DraftFile
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.Provider
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Properties
import javax.mail.Session
import javax.mail.internet.AddressException
import javax.mail.internet.MimeMessage
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MailFormatTest {
    private val session = Session.getInstance(Properties())
    private val account = Account(
        "a", Provider.CUSTOM, "Jörg Test", "me@x.de", "me", "me", Provider.CUSTOM.imap, Provider.CUSTOM.smtp,
    )
    private val header = MailHeader("a", 1, 1, "", "me@x.de", "", 0, true, Box.DRAFTS)

    @Before fun setUp() = MailFormat.prepare()

    private fun raw(draft: Draft, strict: Boolean = true, vararg skip: String): String {
        val out = ByteArrayOutputStream()
        MailFormat.build(session, account, draft, strict).writeTo(out, skip)
        return out.toString("ISO-8859-1")
    }

    private fun parse(raw: String) = MimeMessage(session, ByteArrayInputStream(raw.toByteArray(Charsets.ISO_8859_1)))

    @Test fun attachmentsSurviveRoundTrip() {
        val data = ByteArray(200_000) { (it * 31).toByte() }
        val file = File.createTempFile("test", ".bin").apply { writeBytes(data); deleteOnExit() }
        val note = File.createTempFile("test", ".txt").apply { writeText("Grüße"); deleteOnExit() }
        val message = parse(raw(Draft(
            "a", to = "eva@x.de", subject = "Prüfung ✓", text = "Schöne Grüße",
            files = listOf(
                DraftFile(file.path, "Rechnung März 2026.pdf", "application/pdf", 0),
                DraftFile(note.path, "notiz.txt", "text/plain", 0),
            ),
        )))
        val body = MailFormat.read(message, header)
        assertEquals("Prüfung ✓", message.subject)
        assertEquals("Schöne Grüße", body.text?.trim())
        assertEquals(listOf("Rechnung März 2026.pdf", "notiz.txt"), body.attachments.map { it.name })
        assertEquals(listOf("application/pdf", "text/plain"), body.attachments.map { it.mimeType })
        val parts = MailFormat.collect(message).attachments
        assertArrayEquals(data, parts[0].first.inputStream.readBytes())
        assertEquals("Grüße", parts[1].first.inputStream.readBytes().toString(Charsets.UTF_8))
    }

    @Test fun recipientsAndThread() {
        val draft = Draft(
            "a", to = "\"Müller, Hans\" <hans@x.de>, eva@x.de", cc = "tim@x.de", bcc = "geheim@x.de",
            text = "x", inReplyTo = "<2@x>", references = "<1@x>",
        )
        val body = MailFormat.read(parse(raw(draft)), header)
        assertEquals("\"Müller, Hans\" <hans@x.de>, eva@x.de", body.to)
        assertEquals(listOf("hans@x.de", "eva@x.de"), body.toAll)
        assertEquals("tim@x.de" to "geheim@x.de", body.cc to body.bcc)
        assertEquals("<2@x>" to "<1@x> <2@x>", body.inReplyTo to body.references)
        // So überträgt SMTPTransport die Mail: ohne die Bcc-Zeile.
        assertFalse("geheim" in raw(draft, true, "Bcc"))
        assertEquals(4, MailFormat.build(session, account, draft, true).allRecipients.size)
    }

    @Test fun unfinishedAddressOnlyInDrafts() {
        val draft = Draft("a", to = "eva@", text = "x")
        assertThrows(AddressException::class.java) { MailFormat.build(session, account, draft, true) }
        assertEquals("eva@", MailFormat.read(parse(raw(draft, strict = false)), header).to)
    }

    @Test fun suggestionsMakeValidRecipients() {
        val contact = com.xaytag.mail.core.Contact("Müller, \"Hans\"", "hans@x.de", 1)
        val draft = com.xaytag.mail.core.tidyRecipients(Draft("a", to = com.xaytag.mail.core.complete("eva@x.de, ha", contact), text = "x"))
        val found = MailFormat.recipients(draft)
        assertEquals(listOf("eva@x.de", "hans@x.de"), found.map { it.address })
        assertEquals("Müller, \"Hans\"", found[1].name)
        MailFormat.checkRecipients(draft)
    }

    @Test fun messageIdHidesDevice() {
        assertTrue(MailFormat.build(session, account, Draft("a", to = "eva@x.de"), true).messageID.endsWith("@x.de>"))
    }
}
