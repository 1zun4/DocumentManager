package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.payment.Invoice
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
@Serializable
public data class Transcript(val text: String, val code: Payment? = null, val invoice: Invoice? = null) {
    public fun mayHoldCode(today: LocalDate): Boolean {
        if (code != null || invoice != null || !text.contains("iban", ignoreCase = true)) return false
        val sent = Letter(text, today).date
        return sent == null || sent >= today.minusDays(60)
    }
}

/** @agent claude-opus-5-6 */
@Serializable
public data class Reading(
    val title: String = "",
    @Serializable(with = DateSerializer::class) val created: LocalDate? = null,
    val correspondent: String? = null,
    val letterhead: String? = null,
    val type: String? = null,
    val payment: Payment? = null,
    val proposed: Payment? = null,
    val deadlines: List<Deadline> = emptyList(),
) {
    internal fun isDue(today: LocalDate, days: Long): Boolean {
        val due = payment?.due ?: created
        return payment?.amount != null && due != null && due >= today.minusDays(days)
    }

    internal fun isOpen(today: LocalDate): Boolean = isDue(today, days = 14)
}
