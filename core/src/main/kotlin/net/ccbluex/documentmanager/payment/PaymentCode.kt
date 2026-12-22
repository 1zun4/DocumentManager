package net.ccbluex.documentmanager.payment

import java.net.URLDecoder

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public object PaymentCode {
    public fun parse(text: String): Payment? =
        when {
            text.startsWith("BCD") -> giroCode(text)
            text.startsWith("bank://singlepaymentsepa", ignoreCase = true) -> bezahlCode(text)
            else -> null
        }

    private fun giroCode(text: String): Payment? {
        val lines = text.lines().map { it.trim() }
        if (lines.size < 7 || lines[0] != "BCD" || lines[3] != "SCT") return null
        val iban = Iban.parse(lines[6]) ?: return null
        val amount = lines.getOrNull(7)?.takeIf { it.startsWith("EUR") }?.let { Amount.parse(it.removePrefix("EUR")) }
        val reference = lines.getOrNull(9)?.ifBlank { null } ?: lines.getOrNull(10)?.ifBlank { null }
        return Payment(
            recipient = lines[5],
            iban = iban,
            bic = lines[4].ifBlank { null },
            amount = amount,
            reference = reference,
        )
    }

    private fun bezahlCode(text: String): Payment? {
        val query =
            text
                .substringAfter('?', "")
                .split('&')
                .mapNotNull { pair ->
                    val key =
                        pair.substringBefore('=', "").lowercase().ifEmpty {
                            return@mapNotNull null
                        }
                    key to decoded(pair.substringAfter('=')).trim()
                }
                .toMap()
        val iban = query["iban"]?.let(Iban::parse) ?: return null
        return Payment(
            recipient = query["name"].orEmpty(),
            iban = iban,
            bic = query["bic"]?.ifBlank { null },
            amount = query["amount"]?.let { Amount.parse(it, query["currency"]?.uppercase() ?: "EUR") },
            reference = query["reason"]?.ifBlank { null },
        )
    }

    private fun decoded(value: String): String =
        try {
            URLDecoder.decode(value, "UTF-8")
        } catch (_: IllegalArgumentException) {
            value
        }

    public fun encode(payment: Payment): String? {
        val iban = payment.iban ?: return null
        if (payment.amount != null && payment.amount.currency != "EUR") return null
        val reference = payment.reference.orEmpty().take(140)
        val structured = reference.startsWith("RF") && reference.length <= 25 && reference.none { it.isWhitespace() }
        return listOf(
                "BCD",
                "002",
                "1",
                "SCT",
                payment.bic.orEmpty(),
                payment.recipient.take(70),
                iban.value,
                payment.amount?.takeIf { it.cents > 0 }?.paperless.orEmpty(),
                "",
                if (structured) reference else "",
                if (structured) "" else reference,
            )
            .dropLastWhile { it.isEmpty() }
            .joinToString("\n")
    }
}
