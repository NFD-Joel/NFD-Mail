package com.xaytag.mail.data

import com.xaytag.mail.core.Account
import com.xaytag.mail.core.MailHeader
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async

/** Lädt jeden Anhang nur einmal. Läuft der Download schon, warten alle auf denselben. */
class Downloads(private val scope: CoroutineScope, private val files: Files, private val service: MailService) {
    private val running = mutableMapOf<String, Deferred<File>>()

    @OptIn(ExperimentalCoroutinesApi::class)
    @Synchronized
    fun get(account: Account, mail: MailHeader, index: Int, name: String): Deferred<File> {
        val key = "${mail.key}/$index"
        // Android darf den Zwischenspeicher jederzeit leeren, dann muss die Datei neu geladen werden.
        running[key]?.takeIf { !it.isCancelled && (!it.isCompleted || it.getCompleted().exists()) }?.let { return it }
        return scope.async(Dispatchers.IO) {
            files.cached(mail.key, index, name) { service.download(account, mail, index, it) }
        }.also { running[key] = it }
    }
}
