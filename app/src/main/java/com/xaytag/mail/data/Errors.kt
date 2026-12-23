package com.xaytag.mail.data

import javax.mail.AuthenticationFailedException
import javax.mail.internet.AddressException

/** Macht aus einem Fehler einen Satz, mit dem man etwas anfangen kann. */
fun explain(e: Throwable): String {
    val chain = generateSequence(e) { it.cause }.take(6).toList()
    return when {
        chain.any { it is AuthenticationFailedException } ->
            "Sign-in rejected. Check the address and app password. If you changed your main password, you need " +
                "a new app password (Settings > tap the account). (${e.message.orEmpty().trim()})"
        chain.any { it is javax.mail.MessageRemovedException } -> "This mail no longer exists on the server."
        chain.any { it is AddressException } -> "One of the recipient addresses is not valid"
        chain.any { it is java.security.GeneralSecurityException && it !is java.security.cert.CertificateException } &&
            chain.none { it is javax.net.ssl.SSLException } ->
            "The saved password can no longer be read. Please enter it again (Settings > tap the account)."
        // GrapheneOS meldet ein entzogenes Netzwerkrecht wie ein ausgefallenes Netz, nicht als Rechtefehler.
        chain.any { it is java.net.UnknownHostException || it is java.net.SocketException } ->
            "No connection to the server. Check your internet, and check in App info > Permissions that " +
                "Network is allowed."
        chain.any { it is java.net.SocketTimeoutException } -> "The server is not responding"
        else -> e.message ?: e.javaClass.simpleName
    }
}
