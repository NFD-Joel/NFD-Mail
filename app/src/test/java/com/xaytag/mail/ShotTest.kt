package com.xaytag.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import com.xaytag.mail.core.*
import com.xaytag.mail.core.Box as MB
import com.xaytag.mail.ui.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h800dp-420dpi", application = App::class)
class ShotTest {
    private val app get() = ApplicationProvider.getApplicationContext<App>()
    private val now = System.currentTimeMillis()
    private fun acc(id: String, p: Provider, mail: String) = Account(id, p, "Jo", mail, "", "", p.imap, p.smtp)
    private val accounts = listOf(acc("i", Provider.ICLOUD, "jo@icloud.com"), acc("g", Provider.GMAIL, "jo@gmail.com"))
    private fun m(uid: Long, acc: String, name: String, subject: String, hours: Long, read: Boolean) =
        MailHeader(acc, 1, uid, name, "$uid@x.de", subject, now - hours * 3_600_000, read)
    private val mails = listOf(
        m(1, "i", "Ana Sosa", "Motor quote", 1, false), m(2, "g", "GitHub", "Build finished", 2, false),
        m(3, "i", "Luis Benítez", "Photos from the workshop with a really long subject line that must be cut", 26, true),
        m(4, "g", "Maria Klein", "Holiday plans", 30, true), m(5, "i", "", "", 80, true),
        m(6, "g", "Newsletter with an extremely long sender name", "Deals", 100, true),
    )
    private val previews = mapOf(
        mails[0].key to Preview("Here are the prices for both windings", listOf(Attachment(0, "quote.pdf", "application/pdf", 1), Attachment(1, "a.png", "image/png", 1))),
        mails[1].key to Preview("All checks have passed on main", emptyList()),
        mails[2].key to Preview("See attached", listOf(Attachment(0, "a_very_long_file_name_from_the_camera_2026_12_21_part_one.jpg", "image/jpeg", 1))),
        mails[3].key to Preview("Shall we meet on the 26th?", emptyList()),
    )
    private val state = UiState(
        accounts = accounts, previews = previews,
        lists = mails.groupBy { ListKey(it.accountId, Category.INBOX) },
    )

    private fun shot(name: String, dark: Boolean, black: Boolean = false, content: @Composable (MailViewModel) -> Unit) {
        val vm = MailViewModel(app)
        captureRoboImage("shots/$name.png") {
            CompositionLocalProvider(LocalDark provides dark) {
                MaterialTheme(colorScheme = appColors(dark, black)) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) { content(vm) }
                }
            }
        }
    }

    private val thread = listOf(
        m(20, "i", "Ana Sosa", "Motor quote", 60, true).copy(messageId = "<a>"),
        m(21, "i", "Jo", "Re: Motor quote", 50, true).copy(box = MB.SENT, messageId = "<b>", references = listOf("<a>")),
        mails[0].copy(messageId = "<c>", references = listOf("<a>", "<b>")),
    )
    private val talk = UiState(
        accounts = accounts, previews = previews + (thread[0].key to Preview("Could you send me the prices?", emptyList())) + (thread[1].key to Preview("Sure, tomorrow", emptyList())),
        lists = mapOf(
            ListKey("i", Category.INBOX) to listOf(thread[0], thread[2], mails[2]), ListKey("i", Category.SENT) to listOf(thread[1]),
            ListKey("g", Category.INBOX) to listOf(mails[1], mails[3]),
        ),
    )
    @Test fun screens() {
        val l = listOf(
            mails[0].copy(listInfo = ""), mails[1].copy(fromAddress = "notifications@github.com", listInfo = "0"), mails[2].copy(listInfo = ""),
            mails[3].copy(subject = "Factura electronica", fromName = "ANDE", listInfo = ""), mails[5].copy(listInfo = "1 https://x.de/u"),
            mails[4].copy(fromAddress = "info@shop.de", fromName = "Shop", subject = "Your order has shipped", listInfo = "", read = false),
        )
        val st = UiState(accounts = accounts, previews = previews, lists = l.groupBy { ListKey(it.accountId, Category.INBOX) })
        shot("a1", false) { InboxScreen(st, it, SnackbarHostState(), InboxMemory()) }
        shot("a2", true) { InboxScreen(st.copy(sort = SortMode.TOPIC), it, SnackbarHostState(), InboxMemory()) }
        shot("a3", false) { InboxScreen(st.copy(topic = "personal"), it, SnackbarHostState(), InboxMemory()) }
        shot("a4", true) { TopicsScreen(st.copy(topics = TopicSettings(custom = listOf("Trip"), rules = mapOf("@taller.com.py" to "work"))), it, SnackbarHostState()) }
        val body = MailBody("<p>x</p>", "Big sale", emptyList(), "jo@gmail.com", "", "", emptyList(), emptyList(), "a@x.de", "<c>", null, null)
        shot("a5", false) { ReadScreen(l[4], st.copy(body = body.copy(html = null)), it, SnackbarHostState()) }
    }
}
