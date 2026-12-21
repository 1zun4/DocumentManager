package net.ccbluex.documentmanager.payment

import java.time.LocalDate
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer

/** @agent claude-opus-5-5 */
@Serializable
public data class Payment(
    val recipient: String,
    @Serializable(with = IbanSerializer::class) val iban: Iban?,
    val bic: String? = null,
    val amount: Amount? = null,
    val reference: String? = null,
    @Serializable(with = DateSerializer::class) val due: LocalDate? = null,
)
