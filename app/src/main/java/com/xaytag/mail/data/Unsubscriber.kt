package com.xaytag.mail.data

import java.net.HttpURLConnection
import java.net.URL

/** Abmeldung mit einem Klick nach RFC 8058. Schickt nur diese eine Zeile, ohne Cookies und ohne Weiterleitungen. */
object Unsubscriber {
    fun oneClick(url: String) {
        val target = URL(url)
        // Nur echte Namen im Internet, keine Adressen im eigenen Netz.
        val host = target.host.lowercase()
        require(target.protocol == "https" && '.' in host && host.any { it.isLetter() } && ':' !in host && !host.endsWith(".local")) {
            "This link cannot be used"
        }
        val connection = target.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.setRequestProperty("User-Agent", "NFD Mail")
            connection.outputStream.use { it.write("List-Unsubscribe=One-Click".toByteArray()) }
            check(connection.responseCode in 200..299) { "The sender did not accept it (${connection.responseCode})" }
        } finally {
            connection.disconnect()
        }
    }
}
