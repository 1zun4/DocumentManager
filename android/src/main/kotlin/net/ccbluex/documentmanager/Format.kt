package net.ccbluex.documentmanager

import java.text.DecimalFormatSymbols
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Currency
import net.ccbluex.documentmanager.payment.Amount

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
fun Amount.formatted(): String {
    val known = runCatching { Currency.getInstance(currency) }.getOrNull() ?: return "${number()} $currency"
    return NumberFormat.getCurrencyInstance().apply { currency = known }.format(decimal)
}

/** @agent claude-opus-5-6 */
fun Amount.number(): String =
    if (DecimalFormatSymbols.getInstance().decimalSeparator == ',') plain.replace('.', ',') else plain

/** @agent claude-opus-5-6 */
fun List<Amount>.total(): String = groupBy {
    it.currency
}
    .map { (currency, amounts) -> Amount(amounts.sumOf { it.cents }, currency).formatted() }
    .joinToString(" + ")

/** @agent claude-opus-5-5 */
fun LocalDate.formatted(): String = format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
