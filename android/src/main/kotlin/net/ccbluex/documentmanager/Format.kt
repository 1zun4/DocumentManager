package net.ccbluex.documentmanager

import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import net.ccbluex.documentmanager.payment.Amount

/** @agent claude-opus-5-5 */
fun Amount.formatted(): String {
    val format = NumberFormat.getCurrencyInstance()
    runCatching { Currency.getInstance(currency) }.getOrNull()?.let { format.currency = it }
    return format.format(decimal)
}

/** @agent claude-opus-5-5 */
fun LocalDate.formatted(): String = format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
