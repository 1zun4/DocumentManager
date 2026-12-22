package net.ccbluex.documentmanager.paperless

import java.time.LocalDate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import net.ccbluex.documentmanager.archive.Contact
import net.ccbluex.documentmanager.archive.Reminder
import net.ccbluex.documentmanager.date
import net.ccbluex.documentmanager.payment.Amount
import net.ccbluex.documentmanager.payment.Iban
import net.ccbluex.documentmanager.payment.Payment

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public enum class Field(public val label: String, public val dataType: String) {
    RECIPIENT("Recipient", "string"),
    IBAN("IBAN", "string"),
    BIC("BIC", "string"),
    AMOUNT("Amount", "monetary"),
    REFERENCE("Reference", "string"),
    REFERENCE_REST("Reference, continued", "string"),
    DUE("Due date", "date"),
    PAID("Paid", "boolean"),
    PAID_ON("Paid on", "date"),
    CONTACT("Contact", "string"),
    REMINDER("Reminder", "date"),
    NOTE("Reminder note", "string");

    public companion object {
        public fun of(
            payment: Payment?,
            contact: Contact?,
            paid: Boolean? = null,
            reminder: Reminder? = null,
            paidOn: LocalDate? = null,
        ): Map<Field, JsonElement> = buildMap {
            if (payment != null) {
                put(RECIPIENT, JsonPrimitive(payment.recipient.take(128)))
                payment.iban?.let { put(IBAN, JsonPrimitive(it.value)) }
                payment.bic?.let { put(BIC, JsonPrimitive(it)) }
                payment.amount?.let { put(AMOUNT, JsonPrimitive(it.paperless)) }
                payment.reference?.let { put(REFERENCE, JsonPrimitive(it.take(128))) }
                payment.reference?.drop(128)?.ifEmpty { null }?.let { put(REFERENCE_REST, JsonPrimitive(it.take(128))) }
                payment.due?.let { put(DUE, JsonPrimitive(it.toString())) }
                put(PAID, JsonPrimitive(paid ?: false))
                paidOn?.takeIf { paid == true }?.let { put(PAID_ON, JsonPrimitive(it.toString())) }
            }
            contact?.let { put(CONTACT, JsonPrimitive(it.text.take(128))) }
            reminder?.date?.let { date ->
                put(REMINDER, JsonPrimitive(date.toString()))
                put(NOTE, JsonPrimitive(reminder.note.take(128)))
            }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Fields(private val ids: Map<Field, Int>) {
    public fun ids(values: Map<Field, JsonElement>): Map<Int, JsonElement> =
        values.mapNotNull { (field, value) -> ids[field]?.let { it to value } }.toMap()

    public fun payment(document: Document): Payment? {
        val payment =
            Payment(
                recipient = text(document, Field.RECIPIENT).orEmpty(),
                iban = text(document, Field.IBAN)?.let(Iban::parse),
                bic = text(document, Field.BIC),
                amount = text(document, Field.AMOUNT)?.let(Amount::paperless),
                reference = text(document, Field.REFERENCE)?.plus(text(document, Field.REFERENCE_REST).orEmpty()),
                due = text(document, Field.DUE)?.let(::date),
            )
        return payment.takeIf { it != Payment(recipient = "", iban = null) }
    }

    public fun contact(document: Document): Contact? = text(document, Field.CONTACT)?.let(Contact::parse)

    public fun isPaid(document: Document): Boolean = value(document, Field.PAID)?.booleanOrNull ?: false

    public fun paidOn(document: Document): LocalDate? =
        text(document, Field.PAID_ON)?.let(::date).takeIf { isPaid(document) }

    public fun reminder(document: Document): Reminder? =
        text(document, Field.REMINDER)?.let(::date)?.let { Reminder(it, text(document, Field.NOTE).orEmpty()) }

    public fun id(field: Field): Int? = ids[field]

    private fun value(document: Document, field: Field): JsonPrimitive? {
        val id = ids[field] ?: return null
        val value = document.customFields.firstOrNull { it.field == id }?.value
        return if (value == null || value is JsonNull) null else value as? JsonPrimitive
    }

    private fun text(document: Document, field: Field): String? =
        value(document, field)?.contentOrNull?.ifBlank { null }

    public companion object {
        public fun of(existing: List<CustomField>): Fields =
            Fields(
                Field.entries
                    .mapNotNull { field ->
                        existing
                            .firstOrNull {
                                it.name.equals(field.label, ignoreCase = true) && it.dataType == field.dataType
                            }
                            ?.let { field to it.id }
                    }
                    .toMap()
            )

        public suspend fun of(paperless: Paperless, needed: Collection<Field> = Field.entries): Fields {
            val found = of(paperless.customFields())
            val missing = needed.filter { found.id(it) == null }
            return Fields(found.ids + missing.associateWith { paperless.createCustomField(it.label, it.dataType).id })
        }
    }
}
