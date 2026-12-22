package net.ccbluex.documentmanager

import java.net.UnknownHostException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** @agent claude-opus-5-6 */
internal fun webAddress(text: String): HttpUrl {
    val trimmed = text.trim().trimEnd('/')
    val complete = if ("://" in trimmed) trimmed else "https://$trimmed"
    return "$complete/".toHttpUrlOrNull() ?: throw UnknownHostException(text)
}

/** @agent claude-opus-5-6 */
public fun isReadableByOthers(address: String): Boolean {
    val url =
        try {
            webAddress(address)
        } catch (_: UnknownHostException) {
            return false
        }
    return !url.isHttps && !isPrivate(url.host)
}

/** @agent claude-opus-5-6 */
private fun isPrivate(host: String): Boolean =
    when {
        ':' in host -> Regex("::1|fe[89ab].:.*|f[cd]..:.*").matches(host)
        host.all { it.isDigit() || it == '.' } -> host.split('.').size < 4 || privateNumbers.matches(host)
        else -> '.' !in host || privateNames.any { host.endsWith(".$it") }
    }

private val privateNumbers =
    Regex("""(10|127|169\.254|192\.168|172\.(1[6-9]|2\d|3[01])|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7]))\..*""")

private val privateNames = listOf("local", "lan", "home", "internal", "localdomain", "home.arpa", "fritz.box", "ts.net")
