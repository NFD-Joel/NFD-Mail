package com.xaytag.mail.data

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.xaytag.mail.App
import com.xaytag.mail.R
import com.xaytag.mail.core.Category
import com.xaytag.mail.core.ListKey
import com.xaytag.mail.core.MailHeader
import com.xaytag.mail.core.colorIndex
import com.xaytag.mail.core.initials
import com.xaytag.mail.core.mailsFor
import com.xaytag.mail.core.shortDate
import com.xaytag.mail.ui.AppActivity
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Widget mit der Zahl der ungelesenen Mails und den drei neuesten. */
class UnreadWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        schedule(context)
        redraw(context)
    }

    // Vor Android 12 muss die passende Größe von Hand gewählt werden.
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) = redraw(context)

    /** Das letzte Widget wurde entfernt: ab jetzt keine Arbeit im Hintergrund mehr. */
    override fun onDisabled(context: Context) {
        val jobs = context.getSystemService(JobScheduler::class.java)
        jobs.cancel(HOURLY)
        jobs.cancel(NOW)
    }

    private fun redraw(context: Context) {
        val pending = goAsync()
        val app = context.applicationContext as App
        app.scope.launch(Dispatchers.IO) {
            try {
                draw(app)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val OPEN_UNREAD = "com.xaytag.mail.OPEN_UNREAD"
        const val WRITE = "com.xaytag.mail.WRITE"

        /** Gleiche Reihenfolge wie bei den Absendern in ui/Look.kt. */
        private val squares = intArrayOf(
            R.drawable.widget_teal, R.drawable.widget_orange, R.drawable.widget_violet, R.drawable.widget_green, R.drawable.widget_yellow, R.drawable.widget_red, R.drawable.widget_grey,
        )
        /** Ab dieser Höhe in dp passen drei Karten. */
        private const val THREE = 206
        private const val HOURLY = 1
        private const val NOW = 2

        private fun ids(app: App) =
            AppWidgetManager.getInstance(app).getAppWidgetIds(ComponentName(app, UnreadWidget::class.java))

        private fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val service = ComponentName(context, UnreadJob::class.java)
            if (jobs.getPendingJob(HOURLY) == null) {
                jobs.schedule(JobInfo.Builder(HOURLY, service).setPeriodic(TimeUnit.HOURS.toMillis(1)).build())
            }
            jobs.schedule(JobInfo.Builder(NOW, service).setOverrideDeadline(0).build())
        }

        /** Zeichnet das Widget aus dem, was schon auf dem Handy liegt. Fragt nie den Server. */
        fun draw(app: App) {
            val ids = ids(app)
            if (ids.isEmpty()) return
            var total = 0
            val mails = app.store.accounts().flatMap { account ->
                val lists = listOf(Category.INBOX, Category.UNREAD).map { ListKey(account.id, it) }
                    .associateWith { app.store.cachedHeaders(it).orEmpty() }
                val unread = mailsFor(lists, ListKey(account.id, Category.UNREAD))
                total += unread.size + app.store.hiddenUnread(account.id)
                unread
            }.sortedByDescending { it.dateMillis }.take(3)
            val hidden = !app.store.widgetDetails
            val rows = if (hidden) emptyList() else mails.map { it to app.bodies.preview(it)?.text.orEmpty() }
            val manager = AppWidgetManager.getInstance(app)
            // Mit weniger Mails würden die Karten sonst riesig.
            val medium = if (rows.size == 3) R.layout.widget_three else R.layout.widget_small
            ids.forEach { id ->
                val views = if (Build.VERSION.SDK_INT >= 31) {
                    RemoteViews(mapOf(
                        SizeF(140f, 90f) to views(app, R.layout.widget_flat, total, rows.take(2)),
                        SizeF(140f, 108f) to views(app, R.layout.widget_flat, total, rows),
                        SizeF(140f, 176f) to views(app, R.layout.widget_small, total, rows.take(2)),
                        SizeF(140f, THREE.toFloat()) to views(app, medium, total, rows),
                        SizeF(140f, 300f) to views(app, R.layout.widget_large, total, rows),
                    ))
                } else {
                    val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
                    val layout = when {
                        height < 176 -> R.layout.widget_flat
                        height < THREE -> R.layout.widget_small
                        height < 300 -> medium
                        else -> R.layout.widget_large
                    }
                    // Ganz flach ist nur für zwei Zeilen Platz.
                    views(app, layout, total, if (height in 1..107 || height in 176 until THREE) rows.take(2) else rows)
                }
                manager.updateAppWidget(id, views)
            }
        }

        fun views(context: Context, layout: Int, total: Int, mails: List<Pair<MailHeader, String>>, colored: Boolean = (context.applicationContext as App).store.accents): RemoteViews {
            val views = RemoteViews(context.packageName, layout)
            views.setTextViewText(R.id.count, if (total > 999) "999+" else "$total")
            views.setContentDescription(R.id.count, "$total unread")
            if (mails.isEmpty() && total > 0) views.setTextViewText(R.id.empty, "Tap to read")
            views.setViewVisibility(R.id.empty, if (mails.isEmpty()) View.VISIBLE else View.GONE)
            val rows = listOf(
                intArrayOf(R.id.mail1, R.id.sender1, R.id.time1, R.id.subject1, R.id.preview1),
                intArrayOf(R.id.mail2, R.id.sender2, R.id.time2, R.id.subject2, R.id.preview2),
                intArrayOf(R.id.mail3, R.id.sender3, R.id.time3, R.id.subject3, R.id.preview3),
            )
            rows.forEachIndexed { i, (row, sender, time, subject, preview) ->
                val item = mails.getOrNull(i)
                views.setViewVisibility(row, if (item == null) View.GONE else View.VISIBLE)
                val (mail, text) = item ?: return@forEachIndexed
                views.setTextViewText(sender, mail.person)
                val square = if (colored) squares[colorIndex(mail.personAddress, squares.size)] else R.drawable.widget_grey
                views.setInt(intArrayOf(R.id.face1, R.id.face2, R.id.face3)[i], "setBackgroundResource", square)
                if (layout != R.layout.widget_flat) views.setTextViewText(intArrayOf(R.id.face1, R.id.face2, R.id.face3)[i], initials(mail.person))
                if (layout != R.layout.widget_flat) views.setTextViewText(time, shortDate(mail.dateMillis))
                views.setTextViewText(subject, mail.subject.ifBlank { "(No subject)" })
                if (layout == R.layout.widget_large) {
                    views.setTextViewText(preview, text)
                    views.setViewVisibility(preview, if (text.isEmpty()) View.GONE else View.VISIBLE)
                }
            }
            val open = Intent(context, AppActivity::class.java).setAction(OPEN_UNREAD)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            views.setOnClickPendingIntent(
                android.R.id.background,
                PendingIntent.getActivity(context, 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
            if (layout != R.layout.widget_flat) views.setOnClickPendingIntent(
                R.id.write,
                PendingIntent.getActivity(context, 2, Intent(open).setAction(WRITE), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
            return views
        }

        /** Holt den aktuellen Stand vom Server und zeichnet neu. Konten ohne Verbindung behalten ihren alten Stand. */
        fun check(app: App) {
            if (ids(app).isEmpty()) return
            for (account in app.store.accounts()) {
                runCatching {
                    val key = ListKey(account.id, Category.UNREAD)
                    val inboxKey = key.copy(category = Category.INBOX)
                    val inbox = app.store.cachedHeaders(inboxKey).orEmpty()
                    val (total, mails) = app.service.unread(account, inbox + app.store.cachedHeaders(key).orEmpty())
                    app.store.cacheHeaders(key, mails)
                    // Was auf einem anderen Gerät gelesen wurde, darf hier nicht mehr als ungelesen zählen.
                    if (total == mails.size) {
                        val open = mails.map { it.key }.toSet()
                        app.store.cacheHeaders(inboxKey, inbox.map { it.copy(read = it.key !in open) })
                    }
                    app.store.setHiddenUnread(account.id, total - mails.size)
                    mails.take(3).filterNot { app.bodies.has(it) }.forEach { mail ->
                        runCatching { app.bodies.put(mail, app.service.body(account, mail, Lane.BACKGROUND)) }
                    }
                }
                runCatching { if (app.outbox.uploads.value.isEmpty()) app.service.close(account.id, Lane.BACKGROUND) }
            }
            draw(app)
        }
    }
}

class UnreadJob : JobService() {
    private val running = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as App
        running[params.jobId] = app.scope.launch(Dispatchers.IO) {
            try {
                UnreadWidget.check(app)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return false
    }
}
