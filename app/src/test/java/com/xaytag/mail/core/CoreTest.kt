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
        listOf("Heute" to listOf(2L), "Gestern" to listOf(3L), "Letzte 7 Tage" to listOf(1L), "Älter" to listOf(4L)), run(SortMode.DATE))
    @Test fun unread() = assertEquals(
        listOf("Ungelesen" to listOf(3L, 4L), "Gelesen" to listOf(2L, 1L)), run(SortMode.UNREAD))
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
    @Test fun reply() {
        assertEquals("Re: Hallo", replySubject("Hallo"))
        assertEquals("AW: Hallo", replySubject("AW: Hallo"))
        assertEquals("Re: Regal", replySubject("Regal"))
    }
    @Test fun html() = assertEquals(
        "Hallo & tschüss\nZeile", htmlToText("<head><title>x</title></head><p>Hallo &amp; <b>tschüss</b></p>Zeile"))
}
