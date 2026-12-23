package com.xaytag.mail

import android.app.Application
import com.xaytag.mail.data.AccountStore
import com.xaytag.mail.data.BodyCache
import com.xaytag.mail.data.Downloads
import com.xaytag.mail.data.Files
import com.xaytag.mail.data.MailService
import com.xaytag.mail.data.Outbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hält alles, was weiterlaufen muss, auch wenn das Fenster der App geschlossen wird. */
class App : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store by lazy { AccountStore(this) }
    val service by lazy { MailService(store) }
    val files by lazy { Files(this) }
    val bodies by lazy { BodyCache(this) }
    val downloads by lazy { Downloads(scope, files, service) }
    val outbox by lazy { Outbox(this) }

    override fun onCreate() {
        super.onCreate()
        val old = files.retireOpened()
        scope.launch(Dispatchers.IO) {
            old?.deleteRecursively()
            bodies.trim()
        }
    }
}
