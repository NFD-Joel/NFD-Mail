package com.xaytag.mail.data

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.xaytag.mail.App
import com.xaytag.mail.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Tut selbst nichts, sondern sagt Android nur: Hier wird noch gesendet, bitte nicht anhalten. */
class SendService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Outbox.channels(this)
        val notification = NotificationCompat.Builder(this, Outbox.SENDING).setSmallIcon(R.drawable.ic_status)
            .setContentTitle("Sending mail…").setProgress(0, 0, true).setOngoing(true)
            .setContentIntent(Outbox.openApp(this)).build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        ServiceCompat.startForeground(this, 1, notification, type)
        scope.launch {
            (application as App).outbox.uploads.first { it.isEmpty() }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    /** Android erlaubt etwa drei Minuten. Danach läuft der Versand weiter, solange die App nicht angehalten wird. */
    override fun onTimeout(startId: Int) = stopSelf()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
