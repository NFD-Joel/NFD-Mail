package com.xaytag.mail.core

import java.net.URI

/** Ein Link, zerlegt für die Rückfrage vor dem Öffnen. [site] ist der Teil, dem die Seite wirklich gehört. */
data class LinkInfo(val url: String, val host: String, val site: String, val warnings: List<String>)

private val secondLevel = setOf("co", "com", "org", "net", "gov", "gob", "edu", "ac", "or", "ne")

/** Aus "mail.shop.com.py" wird "shop.com.py", aus "a.b.example.com" wird "example.com". */
fun siteOf(host: String): String {
    val parts = host.lowercase().trimEnd('.').split('.')
    if (parts.size <= 2 || parts.all { p -> p.all(Char::isDigit) }) return parts.joinToString(".")
    val keep = if (parts.last().length == 2 && parts[parts.size - 2] in secondLevel) 3 else 2
    return parts.takeLast(keep).joinToString(".")
}

private fun hostOf(url: String): String =
    runCatching { URI(url).host }.getOrNull()?.lowercase()
        ?: url.substringAfter("://", "").takeWhile { it !in "/?#\\" }.substringAfterLast('@').substringBeforeLast(':').lowercase()

private val shownAddress = Regex("(?i)(?:https?://)?((?:[a-z0-9-]+\\.)+[a-z]{2,})(?=[/:?#\\s]|$)")

/** Prüft, was einen Link verdächtig macht. [html] ist die Mail, aus der er stammt. */
fun inspectLink(url: String, html: String?): LinkInfo {
    val host = hostOf(url)
    val site = siteOf(host)
    val warnings = mutableListOf<String>()
    // Steht im Text eine andere Adresse als die, zu der der Link führt?
    val claimed = html?.let { source ->
        Regex("(?is)<a\\b[^>]*?href\\s*=\\s*(\"[^\"]*\"|'[^']*')[^>]*>(.*?)</a>").findAll(source)
            .filter { htmlToText(it.groupValues[1].trim('"', '\'')).trim().trimEnd('/') == url.trimEnd('/') }
            .mapNotNull { shownAddress.matchEntire(htmlToText(it.groupValues[2]).trim().substringBefore(' ').trimEnd('.', ',')
                .substringBefore('?').let { t -> t.substringBefore("://", "").let { s -> if (s.isEmpty()) "" else "$s://" } +
                    t.substringAfter("://").substringBefore('/') })?.groupValues?.get(1) }
            .firstOrNull { siteOf(it) != site }
    }
    if (claimed != null) warnings += "The mail shows $claimed, but this link goes to $site."
    if (host.split('.').any { it.startsWith("xn--") } || host.any { it.code > 127 }) {
        warnings += "The address contains unusual letters that can imitate another site."
    }
    if (host.isNotEmpty() && host.all { it.isDigit() || it == '.' } || ':' in host) {
        warnings += "The link goes to a bare number instead of a name."
    }
    if ('@' in url.substringAfter("://").takeWhile { it !in "/?#" }) warnings += "The part before the @ is only decoration."
    if (url.startsWith("http://", ignoreCase = true)) warnings += "The connection is not encrypted."
    return LinkInfo(url, host, site, warnings)
}
