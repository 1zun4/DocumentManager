package net.ccbluex.documentmanager.edit

import java.io.Serializable as Saveable
import java.time.LocalDate
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.number
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
@Serializable
data class Transfer(
    val recipient: String = "",
    val iban: String = "",
    val bic: String = "",
    val amount: String = "",
    val currency: String = "EUR",
    val reference: String = "",
    @Serializable(with = DateSerializer::class) val due: LocalDate? = null,
) : Saveable {
    val isIbanValid: Boolean
        get() = iban.isBlank() || Iban.parse(iban) != null

    val isAmountValid: Boolean
        get() = amount.isBlank() || amount.none { it.isLetter() || it.isCurrency } && Amount.parse(amount) != null

    val isValid: Boolean
        get() = isIbanValid && isAmountValid

    fun payment(): Payment? {
        if (due == null && listOf(recipient, iban, bic, amount, reference).all { it.isBlank() }) return null
        return Payment(
            recipient = recipient.trim(),
            iban = Iban.parse(iban),
            bic = bic.filterNot { it.isWhitespace() }.uppercase().ifBlank { null },
            amount = Amount.parse(amount, currency),
            reference = reference.trim().ifBlank { null },
            due = due,
        )
    }

    private val Char.isCurrency: Boolean
        get() = category == CharCategory.CURRENCY_SYMBOL

    companion object {
        private const val serialVersionUID = 1L

        fun of(payment: Payment): Transfer =
            Transfer(
                recipient = payment.recipient,
                iban = payment.iban?.grouped.orEmpty(),
                bic = payment.bic.orEmpty(),
                amount = payment.amount?.number().orEmpty(),
                currency = payment.amount?.currency ?: "EUR",
                reference = payment.reference.orEmpty(),
                due = payment.due,
            )
    }
}
