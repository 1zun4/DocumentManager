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
    val url = known(address) ?: return false
    val isUnfinished = isNumber(url.host) && url.host.split('.').size < 4
    return !url.isHttps && !isUnfinished && !isAtHome(url.host) && !url.host.endsWith(".ts.net")
}

/** @agent claude-opus-5-6 */
public fun canKeepPassword(old: String, new: String): Boolean {
    val from = known(old)?.host ?: return false
    val to = known(new)?.host ?: return false
    return !isReadableByOthers(new) && (from == to || isAtHome(from) && isAtHome(to))
}

/** @agent claude-opus-5-6 */
public fun isInHomeNetwork(address: String): Boolean = known(address)?.host?.let(::isAtHome) == true

/** @agent claude-opus-5-6 */
private fun known(address: String): HttpUrl? =
    try {
        webAddress(address)
    } catch (_: UnknownHostException) {
        null
    }

/** @agent claude-opus-5-6 */
private fun isNumber(host: String): Boolean = host.all { it.isDigit() || it == '.' }

/** @agent claude-opus-5-6 */
private fun isAtHome(host: String): Boolean =
    when {
        ':' in host -> Regex("::1|fe[89ab].:.*|f[cd]..:.*").matches(host)
        isNumber(host) -> privateNumbers.matches(host)
        else -> '.' !in host || privateNames.any { host.endsWith(".$it") }
    }

private val privateNumbers =
    Regex("""(10|127|169\.254|192\.168|172\.(1[6-9]|2\d|3[01])|100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7]))\..*""")

private val privateNames = listOf("local", "lan", "home", "internal", "localdomain", "home.arpa", "fritz.box")
