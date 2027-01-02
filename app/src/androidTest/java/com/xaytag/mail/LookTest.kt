package com.xaytag.mail

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Attachment
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.ListKey
import com.xaytag.mail.core.MailBody
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.Preview
import com.xaytag.mail.core.Provider
import com.xaytag.mail.core.ThemeMode
import com.xaytag.mail.core.TopicSettings
import com.xaytag.mail.ui.Look
import com.xaytag.mail.ui.MailViewModel
import com.xaytag.mail.ui.AppActivity
import com.xaytag.mail.ui.Screen
import com.xaytag.mail.ui.UiState
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import org.junit.runner.RunWith

/** Prüft die Oberfläche mit erfundenen Mails, ohne Konto und ohne Server. */
@RunWith(AndroidJUnit4::class)
class LookTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val device = UiDevice.getInstance(inst)
    private val shots = File(context.filesDir, "shots").apply { mkdirs() }

    @get:Rule val onFailure = object : TestWatcher() {
        override fun failed(e: Throwable?, d: Description) {
            device.takeScreenshot(File(shots, "FAIL-${d.methodName}.png"))
        }
    }

    private fun account(id: String, p: Provider, mail: String) = Account(id, p, "Joel", mail, mail, mail, p.imap, p.smtp)
    private val accounts = listOf(account("a", Provider.ICLOUD, "joel@icloud.com"), account("b", Provider.GMAIL, "joel@gmail.com"))
    private val now = System.currentTimeMillis()
    private fun mail(n: Long, who: String, address: String, subject: String, hours: Int, read: Boolean, account: String = "a") =
        MailHeader(account, 1, n, who, address, subject, now - hours * 3_600_000L, read, messageId = "<$n@x>")
    private val mails = listOf(
        mail(1, "School office", "office@school.example", "Exam dates", 0, false),
        mail(2, "Parts supplier", "sales@parts.example", "Your order is ready", 1, false, "b"),
        mail(3, "Workshop", "chef@workshop.example", "Holiday hours", 26, true),
        mail(4, "GitHub", "noreply@github.example", "NFD-Notes: build passed", 27, true, "b"),
        mail(5, "Maria Klein", "maria@example.org", "Shall we meet on the 26th?", 60, true),
        mail(6, "Bank", "info@bank.example", "Your statement", 90, true),
    )
    private val texts = listOf("The dates for January are attached.", "Bearing 6204 can be picked up.", "We are closed until January 4.", "All checks were successful.", "I would be free in the afternoon.", "It is ready to view.")

    private fun state(look: Look = Look(), screen: Screen = Screen.Inbox, body: MailBody? = null) = UiState(
        accounts = accounts, screen = screen, body = body, look = look, topics = TopicSettings(on = false),
        lists = accounts.flatMap { a ->
            val own = mails.filter { it.accountId == a.id }
            listOf(ListKey(a.id, Category.INBOX) to own, ListKey(a.id, Category.UNREAD) to own.filter { !it.read })
        }.toMap(),
        previews = mails.mapIndexed { i, m -> m.key to Preview(texts[i], if (i == 0) listOf(Attachment(0, "dates.pdf", "application/pdf", 120_000)) else emptyList()) }.toMap(),
    )

    private lateinit var model: MailViewModel
    private lateinit var activity: AppActivity

    @Suppress("UNCHECKED_CAST")
    private fun set(s: UiState) {
        val field = MailViewModel::class.java.getDeclaredField("_state").apply { isAccessible = true }
        inst.runOnMainSync { (field.get(model) as MutableStateFlow<UiState>).value = s }
        device.waitForIdle()
    }

    private fun run(work: () -> Unit) = ActivityScenario.launch(AppActivity::class.java).use { s ->
        s.onActivity { activity = it; model = ViewModelProvider(it)[MailViewModel::class.java] }
        Thread.sleep(1500)
        work()
    }

    private fun shot(name: String) {
        device.waitForIdle()
        Thread.sleep(900)
        device.takeScreenshot(File(shots, "$name.png"))
    }

    private fun obj(text: String) = device.wait(Until.findObject(By.text(text)), 5000) ?: device.wait(Until.findObject(By.desc(text).pkg(context.packageName)), 3000) ?: throw AssertionError("'$text' nicht da")
    private fun tap(text: String) {
        obj(text).click()
        device.waitForIdle()
    }

    /** Ein Bild aus einer anderen App landet als Anhang in einer neuen Mail, eigene Dateien nicht. */
    @Test fun sharedPicture() = run {
        val uri = context.contentResolver.insert(
            android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            android.content.ContentValues().apply { put("_display_name", "holiday.jpg"); put("mime_type", "image/jpeg") },
        )!!
        context.contentResolver.openOutputStream(uri)!!.use { it.write(ByteArray(5000)) }
        set(state(Look(ThemeMode.LIGHT)))
        val own = android.net.Uri.parse("content://com.xaytag.mail.files/opened/secret.pdf")
        inst.runOnMainSync {
            val i = android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).setType("image/*")
                .putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, arrayListOf(uri, own))
                .putExtra(android.content.Intent.EXTRA_TEXT, "Look at this").putExtra(android.content.Intent.EXTRA_EMAIL, arrayOf("maria@example.org"))
            AppActivity::class.java.getDeclaredMethod("follow", android.content.Intent::class.java).apply { isAccessible = true }.invoke(activity, i)
        }
        obj("holiday.jpg")
        shot("12-shared")
        val draft = model.state.value.draft!!
        assertEquals(listOf("holiday.jpg"), draft.files.map { it.name })
        assertEquals(5000L, draft.files.single().size)
        assertEquals("maria@example.org", draft.to)
        assertTrue(draft.text.startsWith("Look at this"))
        // Eine Mailadresse aus einer anderen App. Die angefangene Mail bleibt erhalten.
        inst.runOnMainSync {
            AppActivity::class.java.getDeclaredMethod("follow", android.content.Intent::class.java).apply { isAccessible = true }
                .invoke(activity, android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:chef@workshop.example?subject=Hello")))
        }
        repeat(40) { if (model.state.value.draft?.to != "chef@workshop.example") Thread.sleep(200) }
        assertEquals("Hello", model.state.value.draft!!.subject)
        inst.runOnMainSync { model.discardDraft() }
        assertEquals("maria@example.org", model.state.value.draft!!.to)
        inst.runOnMainSync { model.discardDraft() }
        // Erledigt: Die App tritt zurück, davor lag die andere.
        repeat(40) { if (device.currentPackageName == context.packageName) Thread.sleep(200) }
        assertTrue(device.currentPackageName != context.packageName)
        // Android bietet die App bei beidem an.
        val pm = context.packageManager
        for (i in listOf(android.content.Intent(android.content.Intent.ACTION_SEND).setType("image/jpeg"), android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:")))) {
            assertTrue(pm.queryIntentActivities(i, 0).any { it.activityInfo.packageName == context.packageName })
        }
        context.contentResolver.delete(uri, null, null)
    }

    @Test fun inbox() = run {
        for ((name, look) in listOf("light" to Look(ThemeMode.LIGHT), "dark" to Look(ThemeMode.DARK), "plain" to Look(ThemeMode.LIGHT, accents = false), "black" to Look(ThemeMode.DARK, black = true))) {
            set(state(look))
            obj("School office")
            shot("01-inbox-$name")
        }
        set(state(Look(ThemeMode.LIGHT)))
        // Auswählen durch Halten und Ziehen, Aktionen direkt sichtbar
        val a = obj("School office").visibleCenter
        val b = obj("Parts supplier").visibleCenter
        device.drag(a.x, a.y, b.x, b.y, 40)
        obj("2 selected")
        listOf("Read", "Archive", "Move", "Delete").forEach { obj(it) }
        assertEquals("Liste ist beim Auswählen verrutscht", a, obj("School office").visibleCenter)
        shot("02-selected")
        tap("Cancel selection")
        tap("Folders and accounts")
        obj("Drafts"); obj("All accounts")
        shot("03-drawer")
        tap("joel@gmail.com")
        obj("Parts supplier")
        assertTrue(device.wait(Until.gone(By.text("School office")), 5000))
        shot("04-account")
        tap("Search mail")
        device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5000).text = "order"
        obj("Your order is ready")
        assertTrue(device.wait(Until.gone(By.text("NFD-Notes: build passed")), 5000))
        shot("05-search")
        tap("Close search")
        obj("Inbox")
        obj("Write")
    }

    @Test fun reading() = run {
        val body = MailBody(
            "<p>Hello Joel,</p><p>the dates for January are attached. Please check them and tell us until Friday if something doesn't fit.</p><p>Kind regards<br>School office</p>", null,
            listOf(Attachment(0, "dates.pdf", "application/pdf", 120_000)), "joel@icloud.com", "", "", listOf("joel@icloud.com"), emptyList(), "office@school.example", "<1@x>", null, null,
        )
        for ((name, mode) in listOf("dark" to ThemeMode.DARK, "light" to ThemeMode.LIGHT, "dark2" to ThemeMode.DARK)) {
            set(state(Look(mode), Screen.Read(mails[0]), body))
            obj("Reply"); obj("Forward"); obj("Delete"); obj("Archive")
            shot("10-read-$name")
        }
        // Bilder: seitlich blättern, nach unten wischen schließt. Geladen wird hier nichts, die Geste ist dieselbe.
        val images = listOf(Attachment(1, "one.jpg", "image/jpeg", 9), Attachment(2, "two.jpg", "image/jpeg", 9))
        set(state(Look(ThemeMode.DARK), Screen.Images(mails[0], images, 0, Screen.Read(mails[0])), body))
        obj("one.jpg")
        val w = device.displayWidth
        val h = device.displayHeight
        device.swipe(w * 8 / 10, h / 2, w * 2 / 10, h / 2, 15)
        obj("two.jpg")
        device.swipe(w / 2, h * 65 / 100, w / 2, h * 30 / 100, 12)
        Thread.sleep(700)
        obj("two.jpg")
        device.swipe(w / 2, h * 35 / 100, w / 2, h * 70 / 100, 12)
        tap("Reply")
        obj("New mail")
        shot("11-compose")
        device.pressBack()
        assertNotNull(model)
        set(state(Look(ThemeMode.LIGHT), Screen.Accounts))
        obj("Color accents")
        shot("12-settings")
        androidx.test.uiautomator.UiScrollable(androidx.test.uiautomator.UiSelector().scrollable(true)).scrollIntoView(androidx.test.uiautomator.UiSelector().text("Swipe gestures"))
        tap("App icon")
        obj("Soft grey")
        shot("13-icon")
        fun launchers() = context.packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(context.packageName), 0).map { it.activityInfo.name.substringAfterLast('.') }
        assertEquals(listOf("MainActivity"), launchers())
        val icon = com.xaytag.mail.ui.AppIcon(context, "com.xaytag.mail.ui.MainActivity", "com.xaytag.mail.Icon")
        try {
            icon.choose(com.xaytag.mail.ui.ICON_COLORS.last())
            assertEquals(listOf("IconSoftGrey"), launchers())
        } finally {
            icon.choose(com.xaytag.mail.ui.ICON_COLORS[0])
        }
        assertEquals(listOf("MainActivity"), launchers())
        assertFalse(model.state.value.locked)
        assertEquals(Box.INBOX, model.state.value.category.box)
    }

    @Test fun widget() {
        val d = context.resources.displayMetrics.density
        val rows = mails.take(3).mapIndexed { i, m -> m to texts[i] }
        val cases = listOf(
            Triple(com.xaytag.mail.R.layout.widget_flat, 96, 2), Triple(com.xaytag.mail.R.layout.widget_flat, 120, 3), Triple(com.xaytag.mail.R.layout.widget_small, 180, 2),
            Triple(com.xaytag.mail.R.layout.widget_three, 206, 3), Triple(com.xaytag.mail.R.layout.widget_three, 224, 3), Triple(com.xaytag.mail.R.layout.widget_large, 304, 3), Triple(com.xaytag.mail.R.layout.widget_small, 180, 0),
        )
        for (night in listOf(false, true)) for (colored in listOf(true, false)) {
            val themed = context.createConfigurationContext(android.content.res.Configuration(context.resources.configuration).apply {
                uiMode = if (night) android.content.res.Configuration.UI_MODE_NIGHT_YES else android.content.res.Configuration.UI_MODE_NIGHT_NO
            })
            val w = (360 * d).toInt()
            val all = android.graphics.Bitmap.createBitmap(w + (24 * d).toInt(), (1440 * d).toInt(), android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(all).apply { drawColor(0xFF6E8796.toInt()) }
            var y = 12 * d
            inst.runOnMainSync {
                for ((layout, height, count) in cases) {
                    val h = (height * d).toInt()
                    val v = com.xaytag.mail.data.UnreadWidget.views(context, layout, if (count == 0) 0 else 12, rows.take(count), colored).apply(themed, android.widget.FrameLayout(themed))
                    v.measure(android.view.View.MeasureSpec.makeMeasureSpec(w, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(h, android.view.View.MeasureSpec.EXACTLY))
                    v.layout(0, 0, w, h)
                    // Nichts darf unten abgeschnitten sein
                    for (id in listOf(com.xaytag.mail.R.id.mail1, com.xaytag.mail.R.id.mail2, com.xaytag.mail.R.id.mail3).take(count)) {
                        val row = v.findViewById<android.view.View>(id)
                        assertTrue("Höhe $height: ${row.bottom / d}", row.bottom + v.paddingBottom / 2 <= h && row.height > 0)
                    }
                    if (layout == com.xaytag.mail.R.layout.widget_three) for (id in listOf(com.xaytag.mail.R.id.subject1, com.xaytag.mail.R.id.subject2, com.xaytag.mail.R.id.subject3)) {
                        val line = v.findViewById<android.widget.TextView>(id)
                        val box = line.parent as android.view.View
                        assertTrue("Text abgeschnitten bei $height", line.height >= line.layout.height && line.bottom <= box.height && box.top >= 0)
                    }
                    canvas.save(); canvas.translate(12 * d, y); v.draw(canvas); canvas.restore()
                    y += h + 12 * d
                }
            }
            File(shots, "20-widget-${if (night) "dark" else "light"}-${if (colored) "color" else "grey"}.png").outputStream().use { all.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** Der Stift im Widget öffnet eine neue Mail, die Fläche die ungelesenen. */
    @Test fun widgetActions() = run {
        set(state())
        inst.runOnMainSync { model.composeFromWidget() }
        obj("New mail")
        device.pressBack()
        obj("School office")
        inst.runOnMainSync { model.openUnread() }
        assertTrue(device.wait(Until.gone(By.text("Workshop")), 5000))
        obj("School office")
    }
}
