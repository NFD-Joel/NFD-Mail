package com.xaytag.mail.core

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreTest {
    private val today = LocalDate.of(2026, 12, 22)
    private fun mail(uid: Long, day: Int, from: String, read: Boolean, acc: String = "a", month: Int = 12) = MailHeader(
        acc, 1, uid, "", from, "s", LocalDateTime.of(2026, month, day, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), read,
    )
    private fun account(id: String) = Account(
        id, Provider.CUSTOM, "", "$id@x.de", "", "", Provider.CUSTOM.imap, Provider.CUSTOM.smtp,
    )
    private val mails = listOf(
        mail(1, 20, "Bob@x.de", true), mail(2, 22, "eva@x.de", true, "b"),
        mail(3, 21, "bob@x.de", false), mail(4, 1, "eva@x.de", false, "b", month = 5),
    )
    private fun run(mode: SortMode) =
        arrange(mails, mode, listOf(account("b"), account("a")), today, ZoneOffset.UTC).map { s -> s.title to s.mails.map { it.uid } }

    @Test fun date() = assertEquals(
        listOf("Today" to listOf(2L), "Yesterday" to listOf(3L), "Last 7 days" to listOf(1L), "Older" to listOf(4L)), run(SortMode.DATE))
    @Test fun unread() = assertEquals(
        listOf("Unread" to listOf(3L, 4L), "Read" to listOf(2L, 1L)), run(SortMode.UNREAD))
    @Test fun senderIgnoresCase() = assertEquals(
        listOf("eva@x.de" to listOf(2L, 4L), "bob@x.de" to listOf(3L, 1L)), run(SortMode.SENDER))
    @Test fun accountOrder() = assertEquals(
        listOf("b@x.de" to listOf(2L, 4L), "a@x.de" to listOf(3L, 1L)), run(SortMode.ACCOUNT))
    @Test fun icloudLogin() {
        assertEquals(listOf("max", "max@icloud.com"), imapUserCandidates(Provider.ICLOUD, "max@icloud.com"))
        assertEquals(listOf("max@gmail.com"), imapUserCandidates(Provider.GMAIL, "max@gmail.com"))
    }
    @Test fun passwords() {
        assertEquals("abcdefgh", cleanPassword(Provider.GMAIL, "abcd efgh "))
        assertEquals("ab-cd ef", cleanPassword(Provider.CUSTOM, "ab-cd ef"))
    }
    @Test fun applePasswordHint() {
        assertEquals(false, looksWrong(Provider.ICLOUD, " abcd-efgh-ijkl-mnop "))
        assertEquals(false, looksWrong(Provider.ICLOUD, ""))
        assertEquals(true, looksWrong(Provider.ICLOUD, "MeinPasswort1"))
        assertEquals(false, looksWrong(Provider.CUSTOM, "MeinPasswort1"))
    }
    @Test fun swipeTogglesRead() {
        val m = mails[0]
        assertEquals(SwipeEffect.SetRead(false), swipeEffect(SwipeAction.TOGGLE_READ, m))
        assertEquals(SwipeEffect.SetRead(true), swipeEffect(SwipeAction.TOGGLE_READ, m.copy(read = false)))
        assertEquals(null, swipeEffect(SwipeAction.NONE, m))
    }
    @Test fun swipeMovesAndRestores() {
        val m = mails[0]
        assertEquals(SwipeEffect.Move(Box.TRASH), swipeEffect(SwipeAction.TRASH, m))
        assertEquals(SwipeEffect.Move(Box.INBOX), swipeEffect(SwipeAction.TRASH, m.copy(box = Box.TRASH)))
        assertEquals(SwipeEffect.Move(Box.ARCHIVE), swipeEffect(SwipeAction.ARCHIVE, m.copy(box = Box.TRASH)))
    }
    @Test fun sentShowsRecipient() {
        val m = mails[0].copy(box = Box.SENT, toAddress = "eva@x.de")
        assertEquals("eva@x.de", m.person)
        assertEquals("Bob@x.de", mails[0].person)
    }
    private val inbox = ListKey("a", Category.INBOX)
    private val unread = ListKey("a", Category.UNREAD)
    @Test fun readMailLeavesUnread() {
        val m = mail(1, 1, "x@x.de", false)
        assertEquals(listOf(m), mailsFor(mapOf(inbox to listOf(m)), unread))
        assertEquals(emptyList<MailHeader>(), mailsFor(mapOf(inbox to listOf(m.copy(read = true)), unread to listOf(m)), unread))
    }
    @Test fun changedMailStaysInUnread() {
        val m = mail(1, 1, "x@x.de", false); val read = m.copy(read = true)
        val lists = mapOf(inbox to listOf(read), unread to listOf(read))
        assertEquals(listOf(read), mailsFor(lists, unread, listOf(read)))
        // Auch nach dem Aktualisieren, wenn der Server sie nicht mehr als ungelesen liefert.
        assertEquals(listOf(read), mailsFor(mergeLoaded(lists, unread, emptyList(), complete = true), unread, listOf(read)))
        assertEquals(emptyList<MailHeader>(), mailsFor(lists, unread))
        assertEquals(emptyList<MailHeader>(), mailsFor(emptyMap(), ListKey("b", Category.UNREAD), listOf(read)))
    }
    @Test fun readOnOtherDevice() {
        val a = mail(1, 1, "x@x.de", false); val b = mail(2, 2, "x@x.de", false)
        val lists = mapOf(inbox to listOf(a, b))
        assertEquals(listOf(b), mailsFor(mergeLoaded(lists, unread, listOf(b), complete = true), unread))
        assertEquals(listOf(b, a), mailsFor(mergeLoaded(lists, unread, listOf(b), complete = false), unread))
    }
    @Test fun oldAnswerKeepsReadState() {
        val m = mail(1, 1, "x@x.de", false); val c = ReadChanges()
        c.begin(m.key, true)
        assertEquals(true, c.apply(listOf(m), 100)[0].read)
        c.done(m.key, 200)
        assertEquals(true, c.apply(listOf(m), 100)[0].read)
        assertEquals(false, c.apply(listOf(m), 300)[0].read)
        c.failed(m.key)
        assertEquals(false, c.apply(listOf(m), 100)[0].read)
    }
    private fun body(to: List<String>, cc: List<String>) = MailBody(
        null, "Hallo", emptyList(), to.joinToString(", "), cc.joinToString(", "), "", to, cc, "bob@x.de", "<2@x>", null, "<1@x>",
    )
    @Test fun replyAllSkipsMyself() {
        val b = body(listOf("Me@x.de", "eva@x.de"), listOf("EVA@x.de", "bob@x.de", "tim@x.de"))
        val d = replyDraft(mails[0], b, setOf("me@x.de"), all = true)
        assertEquals("bob@x.de" to "eva@x.de, tim@x.de", d.to to d.cc)
        assertEquals("", replyDraft(mails[0], b, setOf("me@x.de"), all = false).cc)
        assertEquals("<1@x> <2@x>", referencesFor(d))
        assertEquals("<1@x> <2@x>", referencesFor(d.copy(references = "<1@x>\r\n <2@x>")))
        assertEquals(null, referencesFor(Draft("a")))
    }
    @Test fun forwarding() {
        val d = forwardDraft(mails[0].copy(subject = "Plan"), body(listOf("me@x.de"), emptyList()), "1 Jan", emptyList())
        assertEquals("Fwd: Plan", d.subject)
        assertEquals("", d.to)
        assertEquals(null, d.inReplyTo)
        assertEquals(true, "From: <Bob@x.de>\nDate: 1 Jan\nSubject: Plan\nTo: me@x.de\n\nHallo" in d.text)
        assertEquals("Fwd: Plan", forwardDraft(mails[0].copy(subject = "Fwd: Plan"), body(emptyList(), emptyList()), "", emptyList()).subject)
    }
    @Test fun imagesAndSources() {
        fun file(name: String, type: String) = Attachment(3, name, type, 10)
        assertEquals(true, isImage(file("IMG_1.HEIC", "application/octet-stream")))
        assertEquals(true, isImage(file("Foto", "image/jpeg")))
        assertEquals(false, isImage(file("logo.svg", "image/svg+xml")))
        assertEquals(false, isImage(file("rechnung.pdf", "image/jpeg")))
        val b = body(emptyList(), emptyList()).copy(attachments = listOf(file("a.pdf", "application/pdf")))
        assertEquals(DraftFile("", "a.pdf", "application/pdf", 10, FileSource(mails[0], 3)), filesFrom(mails[0], b).single())
    }
    @Test fun previews() {
        val newsletter = body(emptyList(), emptyList()).copy(
            text = null,
            html = "<head><style>p{}</style></head><!-- x > y --><p>Gr&uuml;&#223;e&nbsp;&amp; mehr</p>\u200C\u034F <a href='x'>https://x.de/abc</a><p>Ende</p>",
        )
        assertEquals("Grüße & mehr Ende", previewOf(newsletter).text)
        assertEquals("Ja, passt.", previewOf(newsletter.copy(text = "Ja, passt.\n\n> Alte Mail\n>> noch älter")).text)
        val files = listOf(Attachment(0, "logo.png", "image/png", 1), Attachment(1, "a.pdf", "application/pdf", 1))
        assertEquals("a.pdf", previewOf(newsletter.copy(attachments = files)).files.first().name)
    }
    @Test fun avatarsAndSearch() {
        assertEquals(listOf("AS", "G", "MK", "?", "ÖB"), listOf("Ana Sosa", "GitHub", "max.klein@x.de", "", "Özil von B").map(::initials))
        assertEquals(colorIndex("A@x.de", 8), colorIndex("a@X.de", 8))
        val m = mails[0].copy(subject = "Motor quote")
        assertEquals(true, matches(m, null, " bob MOTOR "))
        assertEquals(false, matches(m, null, "bob pumpe"))
        assertEquals(true, matches(m, Preview("Neue Pumpe", emptyList()), "bob pumpe"))
    }
    private fun t(uid: Long, box: Box, id: String, vararg refs: String, read: Boolean = true) =
        mail(uid, uid.toInt(), "x@x.de", read).copy(box = box, messageId = id, references = refs.toList())
    @Test fun conversationsAcrossFolders() {
        val a = t(1, Box.INBOX, "<a>"); val b = t(2, Box.SENT, "<b>", "<a>"); val c = t(3, Box.INBOX, "<c>", "<a>", "<b>", read = false)
        val copy = t(3, Box.ARCHIVE, "<c>", "<a>", "<b>"); val other = t(4, Box.INBOX, "<z>"); val none = t(5, Box.INBOX, "")
        val threads = conversations(listOf(c, other, b, copy, a, none))
        assertEquals(listOf(a, b, c), threads[copy.key])
        assertEquals(listOf(other), threads[other.key])
        assertEquals(listOf(none), threads[none.key])
        val groups = groupMails(listOf(a, c, other, none), threads)
        assertEquals(3, groups.size)
        val group = groups.single { it.size == 3 }
        assertEquals(c.key to listOf(a, c), group.head.key to group.mails)
        assertEquals(false, group.head.read)
        assertEquals(c, startOf(group))
        // Unter "Unread" ist nur c sichtbar, verschoben wird trotzdem auch a.
        assertEquals(listOf(a, c), groupMails(listOf(c), threads).single().mails)
        assertEquals(2, groupMails(listOf(a, c), emptyMap()).size)
    }
    @Test fun missingLinkStillConnects() {
        val a = t(1, Box.INBOX, "<a>", "<weg>"); val b = t(2, Box.INBOX, "<b>", "<weg>")
        assertEquals(listOf(a, b), conversations(listOf(a, b))[b.key])
        val foreign = b.copy(accountId = "b")
        assertEquals(1, conversations(listOf(a, foreign))[a.key]?.size)
    }
    @Test fun referenceParsing() {
        assertEquals(listOf("<a@x>", "<b@x>"), referenceIds("<a@x>\r\n\t<b@x>", "<b@x>"))
        assertEquals(emptyList<String>(), referenceIds(null, null))
        assertEquals(12, referenceIds((1..50).joinToString(" ") { "<$it@x>" }, "<50@x>").size)
    }
    @Test fun links() {
        assertEquals(listOf("example.com", "shop.com.py", "bbc.co.uk", "x.de", "10.0.0.1"),
            listOf("a.b.example.com", "mail.shop.com.py", "www.bbc.co.uk", "x.de", "10.0.0.1").map(::siteOf))
        val html = "<p><a class='b' href=\"https://evil.example/pay?a=1&amp;b=2\"><b>https://www.paypal.com/login</b></a> " +
            "<a href='https://click.shop.de/x'>www.shop.de</a> <a href='https://t.co/1'>Read more here</a></p>"
        val evil = inspectLink("https://evil.example/pay?a=1&b=2", html)
        assertEquals("evil.example", evil.site)
        assertEquals(listOf("The mail shows www.paypal.com, but this link goes to evil.example."), evil.warnings)
        assertEquals(emptyList<String>(), inspectLink("https://click.shop.de/x", html).warnings)
        assertEquals(emptyList<String>(), inspectLink("https://t.co/1", html).warnings)
        val odd = inspectLink("http://paypal.com@xn--pypal-4ve.com/a", null)
        assertEquals("xn--pypal-4ve.com" to 3, odd.site to odd.warnings.size)
        assertEquals(2, inspectLink("http://192.168.0.5/x", null).warnings.size)
    }
    @Test fun contacts() {
        val sent = mail(1, 1, "me@x.de", true).copy(box = Box.SENT, toName = "Ana Sosa", toAddress = "ana@x.de")
        val got = mail(2, 2, "ANA@x.de", true); val robot = mail(3, 3, "no-reply@shop.de", true)
        val spam = mail(4, 4, "x@spam.de", true).copy(box = Box.SPAM); val hans = mail(5, 5, "hans@x.de", true).copy(fromName = "Müller, Hans")
        val all = contactsFrom(listOf(sent, got, robot, spam, hans), listOf(Contact("", "tim@firma.de", 6)), setOf("me@x.de"))
        assertEquals(listOf("tim@firma.de", "ana@x.de", "hans@x.de"), all.map { it.address })
        assertEquals(Contact("Ana Sosa", "ana@x.de", 4), all[1])
        fun found(field: String) = suggest(field, all).map { it.address }
        assertEquals(listOf("ana@x.de"), found("sos"))
        assertEquals(listOf("tim@firma.de"), found("ana@x.de, fir"))
        assertEquals(emptyList<String>(), found("ana@x.de, an"))
        assertEquals(emptyList<String>(), found("a"))
        assertEquals("\"Müller, Hans\" <hans@x.de>, ", complete("ha", all[2]))
        assertEquals("\"Müller, Hans\" <hans@x.de>, Ana Sosa <ana@x.de>, ", complete("\"Müller, Hans\" <hans@x.de>, an", all[1]))
        assertEquals("a@x.de", tidyRecipients(Draft("a", to = "a@x.de, ")).to)
    }
    @Test fun signatures() {
        assertEquals("Hallo\n\nJo", withSignature("Hallo\n", " Jo \n"))
        assertEquals("Hallo", withSignature("Hallo", " "))
        val reply = "Ja." + quote("Passt das?", "Ana")
        assertEquals("Ja.\n\nJo\n\nAna wrote:\n> Passt das?", withSignature(reply, "Jo"))
        val below = quote("Passt das?", "Ana") + "\n\nJa."
        assertEquals(true, withSignature(below, "Jo").endsWith("Ja.\n\nJo"))
        val forward = forwardDraft(mails[0], body(emptyList(), emptyList()), "1 Jan", emptyList()).text
        assertEquals(true, withSignature("Schau mal$forward", "Jo").startsWith("Schau mal\n\nJo\n\n---------- Forwarded"))
    }
    private fun topic(from: String, subject: String, list: String = "", rules: Map<String, String> = emptyMap()) =
        topicOf(mail(1, 1, from, true).copy(subject = subject, listInfo = list), TopicSettings(rules = rules))
    @Test fun topicsInThreeLanguages() {
        val news = "0 https://x.de/u"
        listOf("Ihre Rechnung vom Dezember", "Stromrechnung 12/2026", "Your invoice is ready", "Factura electrónica 001", "Recibo de pago")
            .forEach { assertEquals(it, "bills", topic("noreply@firma.de", it)) }
        listOf("Your order has shipped", "Deine Bestellung ist unterwegs", "Tu pedido fue entregado", "Ihr Paket kommt heute")
            .forEach { assertEquals(it, "orders", topic("info@shop.de", it, news)) }
        listOf("Your verification code", "Neue Anmeldung bei Google", "Código de verificación", "Passwort zurücksetzen")
            .forEach { assertEquals(it, "accounts", topic("no-reply@accounts.google.com", it)) }
        assertEquals("newsletters", topic("hello@shop.de", "20% auf alles", news))
        assertEquals("newsletters", topic("hello@shop.de", "Free shipping this week", news))
        assertEquals("updates", topic("notifications@github.com", "[NFD-Mail] Run failed", news))
        assertEquals("updates", topic("noreply@firma.de", "Wartung am Sonntag"))
        assertEquals("school", topic("ana@fiuna.edu.py", "Examen"))
        assertEquals("personal", topic("ana@gmail.com", "Dein Paket ist bei mir"))
        assertEquals("personal", topic("ana@gmail.com", "Berechnung der Wicklung"))
    }
    @Test fun ownRulesWin() {
        val rules = mapOf("@taller.com.py" to "work", "chef@taller.com.py" to "personal", "ana@gmail.com" to customId("Klasse"))
        assertEquals("work", topic("info@mail.taller.com.py", "Factura", rules = rules))
        assertEquals("personal", topic("Chef@Taller.com.py", "Factura", rules = rules))
        assertEquals("own:Klasse", topic("ana@gmail.com", "Hola", rules = rules))
        val s = TopicSettings(custom = listOf("Klasse"), rules = rules)
        assertEquals(2, s.without("Klasse").rules.size)
        assertEquals(null, ruleDomain("ana@gmail.com"))
        assertEquals("taller.com.py", ruleDomain("x@taller.com.py"))
        val sections = arrange(listOf(mails[0].copy(subject = "Invoice", listInfo = ""), mails[1].copy(listInfo = "0")), SortMode.TOPIC,
            emptyList(), today, ZoneOffset.UTC, TopicSettings(hidden = setOf("newsletters")))
        assertEquals(listOf("Bills", "Other"), sections.map { it.title })
    }
    @Test fun unsubscribing() {
        val info = listInfoOf("<mailto:out@x.de?subject=leave%20me+1>,\r\n <https://x.de/u?a=1>", "List-Unsubscribe=One-Click", null)
        assertEquals(Unsubscribe(true, "https://x.de/u?a=1", "mailto:out@x.de?subject=leave%20me+1"), unsubscribeOf(info))
        assertEquals("", listInfoOf(null, null, null))
        assertEquals(null, unsubscribeOf(listInfoOf(null, null, "<liste.x.de>")))
        assertEquals(false, unsubscribeOf(listInfoOf("<http://x.de/a>, <mailto:a@x.de>", "List-Unsubscribe=One-Click", null))?.oneClick)
        val draft = unsubscribeDraft("a", unsubscribeOf(info)!!.mail!!)!!
        assertEquals(Triple("out@x.de", "leave me+1", false), Triple(draft.to, draft.subject, draft.sign))
        assertEquals(null, unsubscribeDraft("a", "mailto:a@x.de,b@x.de"))
        assertEquals("a Bcc: b@x.de", unsubscribeDraft("a", "mailto:a@x.de?subject=a%0D%0ABcc:%20b@x.de")?.subject)
    }
    @Test fun fileNames() {
        assertEquals("_.._etc_passwd", safeFileName("/../etc/passwd"))
        assertEquals("_etc", safeFileName("../etc"))
        assertEquals("attachment", safeFileName(" .. "))
        assertEquals("Rechnung März.pdf", safeFileName("Rechnung März.pdf"))
        assertEquals("a_gpj.exe", safeFileName("a\u202Egpj.exe"))
        assertEquals(true, safeFileName("x".repeat(300) + ".pdf").let { it.length <= 100 && it.endsWith(".pdf") })
        assertEquals(listOf("999 B", "2 KB", "1.5 MB", ""), listOf(999L, 1500L, 1_560_000L, -1L).map(::formatSize))
    }
    @Test fun reply() {
        assertEquals("Re: Hallo", replySubject("Hallo"))
        assertEquals("AW: Hallo", replySubject("AW: Hallo"))
        assertEquals("Re: Regal", replySubject("Regal"))
    }
    @Test fun html() = assertEquals(
        "Hallo & tschüss\nZeile", htmlToText("<head><title>x</title></head><p>Hallo &amp; <b>tschüss</b></p>Zeile"))
}
