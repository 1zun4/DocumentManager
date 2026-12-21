package net.ccbluex.documentmanager.payment

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** @agent claude-opus-5-5 */
@JvmInline
public value class Iban private constructor(public val value: String) {
    public val grouped: String
        get() = value.chunked(4).joinToString(" ")

    override fun toString(): String = value

    public companion object {
        public fun parse(text: String): Iban? {
            val compact = text.filterNot { it.isWhitespace() }.uppercase()
            return if (isValid(compact)) Iban(compact) else null
        }

        private fun isValid(iban: String): Boolean =
            iban.length in 15..34 &&
                iban.all { it in '0'..'9' || it in 'A'..'Z' } &&
                iban[0].isLetter() &&
                iban[1].isLetter() &&
                iban[2].isDigit() &&
                iban[3].isDigit() &&
                (iban.drop(4) + iban.take(4))
                    .map { it.digitToInt(36) }
                    .joinToString("")
                    .fold(0) { remainder, digit -> (remainder * 10 + digit.digitToInt()) % 97 } == 1
    }
}

/** @agent claude-opus-5-5 */
@OptIn(ExperimentalSerializationApi::class)
internal object IbanSerializer : KSerializer<Iban?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Iban", PrimitiveKind.STRING).nullable

    override fun serialize(encoder: Encoder, value: Iban?) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value.value)
    }

    override fun deserialize(decoder: Decoder): Iban? =
        if (decoder.decodeNotNullMark()) Iban.parse(decoder.decodeString()) else decoder.decodeNull()
}
