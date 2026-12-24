package com.xaytag.mail.data

import com.icegreen.greenmail.util.GreenMail
import com.icegreen.greenmail.util.ServerSetup
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.DraftFile
import com.xaytag.mail.core.Provider
import com.xaytag.mail.core.Security
import com.xaytag.mail.core.Server
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.Properties
import java.util.concurrent.LinkedBlockingQueue
import javax.mail.Session
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Leitet Verbindungen mit Verzögerung weiter und kann sie einfrieren, ohne sie zu schließen. */
private class SlowNetwork(private val target: Int, private val delayMs: Long) {
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort
    @Volatile private var generation = 0
    @Volatile var connections = 0

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                connections++
                val upstream = Socket("127.0.0.1", target)
                val mine = generation
                pump(client, upstream, mine)
                pump(upstream, client, mine)
            }
        }
    }

    fun freeze() { generation++ }
    fun close() = server.close()

    private fun pump(from: Socket, to: Socket, mine: Int) {
        val queue = LinkedBlockingQueue<Pair<Long, ByteArray>>()
        thread(isDaemon = true) {
            runCatching {
                val buffer = ByteArray(65536)
                while (true) {
                    val n = from.getInputStream().read(buffer)
                    queue.put(System.nanoTime() + delayMs * 1_000_000 to if (n < 0) ByteArray(0) else buffer.copyOf(n))
                    if (n < 0) break
                }
            }
        }
        thread(isDaemon = true) {
            runCatching {
                while (true) {
                    val (due, data) = queue.take()
                    val wait = (due - System.nanoTime()) / 1_000_000
                    if (wait > 0) Thread.sleep(wait)
                    if (mine != generation) continue
                    if (data.isEmpty()) { to.close(); break }
                    to.getOutputStream().write(data)
                    to.getOutputStream().flush()
                }
            }
        }
    }
}

class MailServiceTest {
    private val server = GreenMail(arrayOf(ServerSetup(13993, "127.0.0.1", "imaps"), ServerSetup(13465, "127.0.0.1", "smtps")))
    private lateinit var imap: SlowNetwork
    private lateinit var smtp: SlowNetwork
    private lateinit var account: Account
    private val names = mutableMapOf<Box, String?>()
    private val data = object : AccountData {
        override fun secret(id: String) = "pw"
        override fun setSecret(id: String, value: String) = Unit
        override fun folderName(id: String, box: Box) = names[box]
        override fun setFolderName(id: String, box: Box, name: String?) { names[box] = name }
    }
    private val photo = ByteArray(4_000_000) { (it * 31 + it / 7).toByte() }
    private val photoFile = File.createTempFile("photo", ".jpg").apply { writeBytes(photo); deleteOnExit() }

    // Nur im Test: der Testserver hat ein selbst ausgestelltes Zertifikat.
    private fun service(recentMs: Long = 10_000) = MailService(data, recentMs) { p ->
        listOf("imaps", "smtps").forEach {
            p["mail.$it.ssl.trust"] = "*"
            p["mail.$it.ssl.checkserveridentity"] = "false"
        }
    }

    @Before fun setUp() {
        server.start()
        imap = SlowNetwork(13993, 100)
        smtp = SlowNetwork(13465, 100)
        account = Account(
            "a", Provider.CUSTOM, "Me", "me@x.de", "me", "me",
            Server("127.0.0.1", imap.port, Security.SSL), Server("127.0.0.1", smtp.port, Security.SSL),
        )
        val user = server.setUser("me@x.de", "me", "pw")
        listOf("Trash", "Sent", "Drafts").forEach { server.managers.imapHostManager.createMailbox(user, it) }
        MailFormat.prepare()
        user.deliver(MailFormat.build(Session.getInstance(Properties()), account, draft(), true))
    }

    @After fun tearDown() {
        imap.close(); smtp.close(); server.stop()
    }

    private fun draft() = Draft(
        "a", to = "me@x.de", bcc = "geheim@x.de", subject = "Foto", text = "Hallo",
        files = listOf(DraftFile(photoFile.path, "photo.jpg", "image/jpeg", 0)),
    )

    private fun timed(label: String, limitMs: Long, block: () -> Unit) {
        val ms = measureTimeMillis(block)
        println("ZEIT $label: $ms ms")
        assertTrue("$label dauerte $ms ms", ms < limitMs)
    }

    @Test fun readsDownloadsAndMoves() {
        val service = service()
        val mail = service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS).single()
        timed("Mail öffnen, neue Verbindung", 6000) { assertEquals("photo.jpg", service.body(account, mail).attachments.single().name) }
        timed("Mail öffnen, bestehende Verbindung", 2500) { service.body(account, mail) }
        val target = File.createTempFile("download", ".jpg").apply { deleteOnExit() }
        timed("Anhang 4 MB, neue Verbindung", 8000) { service.download(account, mail, 0, target) }
        assertArrayEquals(photo, target.readBytes())
        timed("Anhang 4 MB, bestehende Verbindung", 5000) { service.download(account, mail, 0, target) }
        timed("Als gelesen markieren", 1500) { service.setRead(account, listOf(mail), true) }
        assertTrue(service.headers(account, Category.INBOX, 50, listOf(mail), Lane.LISTS).single().read)
        assertEquals(0, service.headers(account, Category.UNREAD, 50, emptyList(), Lane.LISTS).size)
        var moved = mail
        timed("In den Papierkorb", 2500) { moved = service.move(account, listOf(mail), Box.TRASH).firstOrNull() ?: mail }
        assertEquals(0, service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS).size)
        assertEquals(1, service.headers(account, Category.TRASH, 50, emptyList(), Lane.LISTS).size)
        if (moved != mail) {
            service.move(account, listOf(moved), Box.INBOX)
            assertEquals(1, service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS).size)
        }
        println("ZEIT Anmeldungen insgesamt: ${imap.connections}")
    }

    @Test fun recoversFromDeadConnection() {
        val service = service(recentMs = 0)
        val mail = service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS).single()
        val target = File.createTempFile("download", ".jpg").apply { deleteOnExit() }
        service.body(account, mail)
        service.download(account, mail, 0, target)
        imap.freeze()
        timed("Mail öffnen nach totem Netz", 8000) { service.body(account, mail) }
        timed("Anhang nach totem Netz", 10000) { service.download(account, mail, 0, target) }
        assertArrayEquals(photo, target.readBytes())
    }

    @Test fun sendsWithoutBccAndKeepsCopy() {
        val service = service()
        var storeCopy: (() -> Unit)? = null
        timed("Senden 4 MB", 10000) { storeCopy = service.send(account, draft()) }
        val received = server.receivedMessages.filter { it.getHeader("Bcc") == null }
        assertTrue(received.isNotEmpty())
        assertFalse(received.any { "geheim" in it.allHeaders.toList().joinToString { h -> h.value } })
        timed("Kopie in Sent, im Hintergrund", 10000) { storeCopy!!() }
        assertEquals("Foto", service.headers(account, Category.SENT, 50, emptyList(), Lane.LISTS).single().subject)
    }

    @Test fun handlesManyMailsAtOnce() {
        val user = server.setUser("me@x.de", "me", "pw")
        repeat(30) { i ->
            user.deliver(MailFormat.build(
                Session.getInstance(Properties()), account, Draft("a", to = "me@x.de", subject = "Nr $i", text = "x"), true,
            ))
        }
        val service = service()
        val all = service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS)
        assertEquals(31, all.size)
        val (total, newest) = service.unread(account, all)
        assertEquals(31 to all.map { it.key }.toSet(), total to newest.map { it.key }.toSet())
        val some = all.filter { it.subject.startsWith("Nr") }.shuffled()
        timed("30 Mails als gelesen markieren", 4000) { service.setRead(account, some, true) }
        var moved = emptyList<com.xaytag.mail.core.MailHeader>()
        timed("30 Mails verschieben", 5000) { moved = service.move(account, some, Box.TRASH) }
        assertEquals("Foto", service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS).single().subject)
        assertEquals(1, service.unread(account, emptyList()).first)
        val trash = service.headers(account, Category.TRASH, 50, emptyList(), Lane.LISTS)
        assertTrue(trash.size == 30 && trash.all { it.read })
        // Die zurückgegebenen Kennungen müssen zur richtigen Mail gehören, sonst holt Undo die falsche zurück.
        moved.forEach { m -> assertEquals(m.subject, trash.single { it.uid == m.uid }.subject) }
        if (moved.isNotEmpty()) {
            service.move(account, moved.take(5), Box.INBOX)
            assertEquals(
                moved.take(5).map { it.subject }.toSet() + "Foto",
                service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS).map { it.subject }.toSet(),
            )
        }
        println("ZEIT Undo-Kennungen: ${moved.size}")
    }

    @Test fun searchesAndLinksReplies() {
        val user = server.setUser("me@x.de", "me", "pw")
        val session = Session.getInstance(Properties())
        val first = MailFormat.build(session, account, Draft("a", to = "me@x.de", subject = "Angebot Prüfstand", text = "Die Wicklung kostet 300"), true)
        user.deliver(first)
        user.deliver(MailFormat.build(session, account, Draft(
            "a", to = "me@x.de", subject = "Re: Angebot", text = "passt", inReplyTo = first.messageID, references = first.messageID,
        ), true))
        val service = service()
        val boxes = listOf(Box.INBOX, Box.ARCHIVE)
        fun find(query: String, inText: Boolean) = service.search(account, boxes, query, inText).map { it.subject }
        assertEquals(setOf("Angebot Prüfstand", "Re: Angebot"), find("angebot", false).toSet())
        assertEquals(listOf("Angebot Prüfstand"), find("prüfstand", false))
        assertEquals(emptyList<String>(), find("wicklung", false))
        timed("Volltextsuche", 4000) { assertEquals(listOf("Angebot Prüfstand"), find("wicklung", true)) }
        assertEquals(listOf("Angebot Prüfstand"), find("angebot wicklung", true))
        assertEquals(emptyList<String>(), find("gibtesnicht", true))
        val mails = service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS)
        val threads = com.xaytag.mail.core.conversations(mails)
        assertEquals(2, threads.getValue(mails.first { it.subject == "Re: Angebot" }.key).size)
        assertEquals(1, threads.getValue(mails.first { it.subject == "Foto" }.key).size)
    }

    @Test fun deletesForeverOnlyFromTrash() {
        val user = server.setUser("me@x.de", "me", "pw")
        fun deliver(subject: String) = user.deliver(MailFormat.build(
            Session.getInstance(Properties()), account, Draft("a", to = "me@x.de", subject = subject, text = "x"), true,
        ))
        repeat(5) { deliver("Nr $it") }
        val service = service()
        fun inbox() = service.headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS)
        fun trash() = service.headers(account, Category.TRASH, 50, emptyList(), Lane.LISTS).map { it.subject }.toSet()
        org.junit.Assert.assertThrows(IllegalStateException::class.java) { service.deleteForever(account, inbox().take(1)) }
        assertEquals(6, inbox().size)
        val trashed = service.move(account, inbox().filter { it.subject.startsWith("Nr") }, Box.TRASH)
        assertEquals(5, trashed.size)
        service.deleteForever(account, trashed.filter { it.subject == "Nr 2" })
        assertEquals(setOf("Nr 0", "Nr 1", "Nr 3", "Nr 4"), trash())
        // Was nach der Rückfrage noch in den Papierkorb kommt, bleibt liegen.
        val contents = service.contents(account, Box.TRASH)
        assertEquals(4, contents.count)
        service.move(account, inbox(), Box.TRASH)
        service.empty(account, Box.TRASH, contents)
        assertEquals(setOf("Foto"), trash())
        assertEquals(0, service.contents(account, Box.SPAM).count)
    }

    @Test fun readsMailingListHeaders() {
        val user = server.setUser("me@x.de", "me", "pw")
        val news = MailFormat.build(Session.getInstance(Properties()), account, Draft("a", to = "me@x.de", subject = "News", text = "x"), true)
        news.setHeader("List-Unsubscribe", "<https://x.de/u>")
        news.setHeader("List-Unsubscribe-Post", "List-Unsubscribe=One-Click")
        user.deliver(news)
        val all = service().headers(account, Category.INBOX, 50, emptyList(), Lane.LISTS)
        assertEquals("1 https://x.de/u", all.single { it.subject == "News" }.listInfo)
        assertEquals("", all.single { it.subject == "Foto" }.listInfo)
    }

    @Test fun savesDraft() {
        val service = service()
        service.saveDraft(account, draft().copy(to = "eva@", files = emptyList()))
        val saved = service.headers(account, Category.DRAFTS, 50, emptyList(), Lane.LISTS).single()
        assertEquals("eva@", service.body(account, saved).to)
    }
}
