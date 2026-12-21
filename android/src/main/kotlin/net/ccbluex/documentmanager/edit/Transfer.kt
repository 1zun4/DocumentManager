package net.ccbluex.documentmanager.edit

import java.text.NumberFormat
import java.time.LocalDate
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-5 */
data class Transfer(
    val recipient: String = "",
    val iban: String = "",
    val bic: String = "",
    val amount: String = "",
    val reference: String = "",
    val due: LocalDate? = null,
) {
    val isIbanValid: Boolean
        get() = iban.isBlank() || Iban.parse(iban) != null

    fun payment(): Payment? {
        if (recipient.isBlank() && iban.isBlank() && amount.isBlank()) return null
        return Payment(
            recipient = recipient.trim(),
            iban = Iban.parse(iban),
            bic = bic.filterNot { it.isWhitespace() }.uppercase().ifBlank { null },
            amount = Amount.parse(amount),
            reference = reference.trim().ifBlank { null },
            due = due,
        )
    }

    companion object {
        fun of(payment: Payment): Transfer =
            Transfer(
                recipient = payment.recipient,
                iban = payment.iban?.grouped.orEmpty(),
                bic = payment.bic.orEmpty(),
                amount =
                    payment.amount
                        ?.let {
                            NumberFormat.getNumberInstance().apply { minimumFractionDigits = 2 }.format(it.decimal)
                        }
                        .orEmpty(),
                reference = payment.reference.orEmpty(),
                due = payment.due,
            )
    }
}
