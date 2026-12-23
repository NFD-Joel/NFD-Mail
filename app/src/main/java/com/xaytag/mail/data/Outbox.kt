package com.xaytag.mail.data

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.xaytag.mail.App
import com.xaytag.mail.R
import com.xaytag.mail.core.Account
import com.xaytag.mail.core.Box
import com.xaytag.mail.core.Draft
import com.xaytag.mail.core.DraftFile
import com.xaytag.mail.ui.MainActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Ergebnis eines Versands. Ist [error] gesetzt, liegt die Mail noch gesichert auf dem Handy. */
data class Outcome(val draft: Draft, val message: String, val error: Boolean)

/** Sendet und speichert Mails im Hintergrund, unabhängig davon, ob die App gerade offen ist. */
class Outbox(private val app: App) {
    private val _uploads = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Laufende Aufgaben: Kennung des Entwurfs und Beschreibung. */
    val uploads: StateFlow<Map<String, String>> = _uploads.asStateFlow()

    private val _outcomes = MutableStateFlow<List<Outcome>>(emptyList())
    /** Bleiben liegen, bis die Oberfläche sie mit [seen] abholt. */
    val outcomes: StateFlow<List<Outcome>> = _outcomes.asStateFlow()

    fun seen(outcome: Outcome) = _outcomes.update { it - outcome }

    fun submit(account: Account, draft: Draft, send: Boolean) {
        _uploads.update { it + (draft.id to if (send) "Sending…" else "Saving draft…") }
        // Hält die App am Leben, wenn man sie verlässt. Klappt der Start nicht, wird trotzdem gesendet.
        runCatching { ContextCompat.startForegroundService(app, Intent(app, SendService::class.java)) }
        app.scope.launch(Dispatchers.IO) {
            var current = draft
            var delivered = false
            val outcome = try {
                app.files.saveDraft(current)
                current = current.copy(files = current.files.map { fetch(it) })
                app.files.saveDraft(current)
                var message = if (send) "Sent" else "Draft saved"
                if (send) {
                    val storeCopy = app.service.send(account, current)
                    delivered = true
                    // Ab hier ist sie raus. Die Sicherung muss sofort weg, sonst würde sie nach einem Absturz doppelt gesendet.
                    app.files.forgetDraft(current)
                    storeCopy?.let { copy ->
                        runCatching { copy() }.onFailure { message = "Sent, but not saved to the Sent folder: ${explain(it)}" }
                    }
                } else {
                    app.service.saveDraft(account, current)
                    delivered = true
                    app.files.forgetDraft(current)
                }
                app.files.removeFiles(current)
                // Die alte Fassung kommt erst in den Papierkorb, wenn die neue sicher ist.
                current.replaces?.let { old ->
                    runCatching { app.service.move(owner(old.accountId), listOf(old), Box.TRASH, Lane.BACKGROUND) }
                }
                Outcome(current, message, error = false)
            } catch (e: Exception) {
                if (delivered) Outcome(current, "Sent", error = false)
                else Outcome(current, (if (send) "Not sent: " else "Draft not saved: ") + explain(e), error = true)
            }
            _outcomes.update { it + outcome }
            if (outcome.error) runCatching { notifyFailure(outcome) }
            _uploads.update { it - draft.id }
        }
    }

    /** Anhänge einer weitergeleiteten Mail werden erst hier geholt, damit man sofort losschreiben kann. */
    private suspend fun fetch(file: DraftFile): DraftFile {
        val source = file.source ?: return file
        if (file.path.isNotEmpty()) return file
        val cached = app.downloads.get(owner(source.mail.accountId), source.mail, source.index, file.name).await()
        val copy = app.files.forSending(file.name)
        cached.copyTo(copy, overwrite = true)
        return file.copy(path = copy.path, size = copy.length())
    }

    private fun owner(id: String): Account =
        app.store.accounts().firstOrNull { it.id == id } ?: error("This account no longer exists")

    private fun notifyFailure(outcome: Outcome) {
        val manager = app.getSystemService(NotificationManager::class.java)
        channels(app)
        manager.notify(
            outcome.draft.id.hashCode(),
            NotificationCompat.Builder(app, FAILED).setSmallIcon(R.drawable.ic_status)
                .setContentTitle("Mail not sent").setContentText(outcome.message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(outcome.message))
                .setContentIntent(openApp(app)).setAutoCancel(true).build(),
        )
    }

    companion object {
        const val SENDING = "sending"
        const val FAILED = "failed"

        fun channels(context: Context) = context.getSystemService(NotificationManager::class.java).createNotificationChannels(
            listOf(
                NotificationChannel(SENDING, "Sending", NotificationManager.IMPORTANCE_LOW),
                NotificationChannel(FAILED, "Mail not sent", NotificationManager.IMPORTANCE_HIGH),
            ),
        )

        fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
