package net.ccbluex.documentmanager.payment

import java.time.LocalDate
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
public data class Payment(
    val recipient: String,
    @Serializable(with = IbanSerializer::class) val iban: Iban?,
    val bic: String? = null,
    val amount: Amount? = null,
    val reference: String? = null,
    @Serializable(with = DateSerializer::class) val due: LocalDate? = null,
) {
    public val isReceipt: Boolean
        get() = this == Payment(recipient = "", iban = null, amount = amount)

    internal fun filledFrom(other: Payment?): Payment =
        copy(
            recipient = recipient.ifBlank { other?.recipient.orEmpty() },
            amount = amount ?: other?.amount,
            reference = reference ?: other?.reference,
            due = due ?: other?.due,
        )
}
