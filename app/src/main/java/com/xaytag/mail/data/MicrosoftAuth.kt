package com.xaytag.mail.data

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.delay
import org.json.JSONObject

data class DeviceCode(
    val userCode: String,
    val url: String,
    val deviceCode: String,
    val intervalSeconds: Long,
    val expiresAt: Long,
)

data class Tokens(val access: String, val refresh: String?, val expiresAt: Long)

/** OAuth per Gerätecode: Code im Browser eingeben, fertig. Kommt ohne Google- oder Microsoft-Dienste aus. */
object MicrosoftAuth {
    private const val BASE = "https://login.microsoftonline.com/consumers/oauth2/v2.0"
    private const val SCOPE =
        "https://outlook.office.com/IMAP.AccessAsUser.All https://outlook.office.com/SMTP.Send offline_access"

    fun start(clientId: String): DeviceCode {
        val o = post("$BASE/devicecode", mapOf("client_id" to clientId, "scope" to SCOPE))
        check(o)
        return DeviceCode(
            o.getString("user_code"), o.getString("verification_uri"), o.getString("device_code"),
            o.optLong("interval", 5), System.currentTimeMillis() + o.getLong("expires_in") * 1000,
        )
    }

    suspend fun await(clientId: String, code: DeviceCode): Tokens {
        var interval = code.intervalSeconds
        while (System.currentTimeMillis() < code.expiresAt) {
            delay(interval * 1000)
            val o = post(
                "$BASE/token",
                mapOf(
                    "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                    "client_id" to clientId, "device_code" to code.deviceCode,
                ),
            )
            when (o.optString("error")) {
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5
                else -> return tokens(o)
            }
        }
        error("Der Code ist abgelaufen. Bitte neu starten.")
    }

    fun refresh(clientId: String, refreshToken: String): Tokens = tokens(
        post(
            "$BASE/token",
            mapOf(
                "grant_type" to "refresh_token", "client_id" to clientId,
                "refresh_token" to refreshToken, "scope" to SCOPE,
            ),
        ),
    )

    private fun tokens(o: JSONObject): Tokens {
        check(o)
        return Tokens(
            o.getString("access_token"),
            o.optString("refresh_token").ifBlank { null },
            System.currentTimeMillis() + (o.getLong("expires_in") - 120) * 1000,
        )
    }

    private fun check(o: JSONObject) {
        if (o.has("error")) {
            error("Microsoft: " + o.optString("error_description", o.getString("error")).lineSequence().first())
        }
    }

    private fun post(url: String, form: Map<String, String>): JSONObject {
        val body = form.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            connection.outputStream.use { it.write(body.toByteArray()) }
            val stream = if (connection.responseCode < 400) connection.inputStream else connection.errorStream
            return JSONObject(stream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
    }
}
