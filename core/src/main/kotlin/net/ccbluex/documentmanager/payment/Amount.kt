package net.ccbluex.documentmanager.payment

import java.math.BigDecimal
import kotlin.math.abs
import kotlinx.serialization.Serializable

/** @agent claude-opus-5-5 */
@Serializable
public data class Amount(val cents: Long, val currency: String = "EUR") {
    public val decimal: BigDecimal
        get() = BigDecimal.valueOf(cents, 2)

    public val plain: String
        get() = "${if (cents < 0) "-" else ""}${abs(cents) / 100}.${(abs(cents) % 100).toString().padStart(2, '0')}"

    public val paperless: String
        get() = "$currency$plain"

    public companion object {
        public fun parse(text: String, currency: String = "EUR"): Amount? {
            val number = text.filter { it.isDigit() || it == ',' || it == '.' }
            if (number.none { it.isDigit() }) return null
            val separator = number.indexOfLast { it == ',' || it == '.' }
            val decimals = number.length - separator - 1
            val hasFraction = separator >= 0 && decimals in 1..2
            val whole = if (hasFraction) number.substring(0, separator) else number
            val fraction = if (hasFraction) number.substring(separator + 1) else ""
            val units = whole.filter { it.isDigit() }.ifEmpty { "0" }.toLongOrNull() ?: return null
            val cents = units * 100 + fraction.padEnd(2, '0').toLong()
            return Amount(if (text.trim().startsWith('-')) -cents else cents, currency)
        }

        public fun paperless(text: String): Amount? {
            val code = text.takeWhile { it.isLetter() }
            val currency = code.uppercase().takeIf { it.length == 3 } ?: "EUR"
            return parse(text.drop(code.length), currency)
        }
    }
}

/** @agent claude-opus-5-6 */
public fun List<Amount>.sums(): List<Amount> = groupBy {
    it.currency
}
    .toList()
    .sortedByDescending { (_, amounts) -> amounts.size }
    .map { (currency, amounts) -> Amount(amounts.sumOf { it.cents }, currency) }
