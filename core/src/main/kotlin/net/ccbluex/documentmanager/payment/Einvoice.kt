package net.ccbluex.documentmanager.payment

import java.io.IOException
import java.io.StringReader
import java.math.RoundingMode
import java.time.LocalDate
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.DateSerializer
import net.ccbluex.documentmanager.date
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.helpers.DefaultHandler

private const val CII = "urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
private const val UBL_INVOICE = "urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
private const val UBL_CREDIT_NOTE = "urn:oasis:names:specification:ubl:schema:xsd:CreditNote-2"
private val SETTLED = setOf("10", "48", "49", "54", "55", "57", "59", "68", "97")
private val CREDITS = setOf("261", "381", "389", "396")
private val GERMAN = setOf("DE", "AT", "CH", "LI")

/** @agent claude-opus-5-5 */
@Serializable
public data class Invoice(
    val seller: String?,
    val number: String?,
    @Serializable(with = DateSerializer::class) val created: LocalDate?,
    val title: String,
    val payment: Payment?,
) {
    public companion object {
        public fun parse(xml: ByteArray): Invoice? {
            val root = document(xml)?.documentElement ?: return null
            return when (root.namespaceURI to root.localName) {
                CII to "CrossIndustryInvoice" -> Cii(root).invoice()
                UBL_INVOICE to "Invoice",
                UBL_CREDIT_NOTE to "CreditNote" -> Ubl(root).invoice()
                else -> null
            }
        }
    }
}

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
private interface Syntax {
    val number: String?
    val type: String?
    val name: String?
    val isGerman: Boolean
    val created: LocalDate?
    val seller: String?
    val payee: String?
    val due: LocalDate?
    val amount: Amount?
    val means: List<Means>
    val reference: String?

    fun invoice(): Invoice {
        val transfer = means.firstOrNull { it.iban != null }
        val owed = amount?.takeIf { it.cents > 0 && type !in CREDITS && means.none { it.code in SETTLED } }
        return Invoice(
            seller = seller,
            number = number,
            created = created,
            title = listOfNotNull(name?.let(::normal) ?: wording(), number).joinToString(" "),
            payment =
                owed?.let {
                    Payment(
                        recipient = payee ?: seller.orEmpty(),
                        iban = transfer?.iban,
                        bic = transfer?.bic,
                        amount = it,
                        reference = reference ?: number,
                        due = due,
                    )
                },
        )
    }

    fun wording(): String =
        when (type) {
            "261",
            "381",
            "396" -> if (isGerman) "Gutschrift" else "Credit note"
            "389" -> if (isGerman) "Gutschrift" else "Self-billed invoice"
            "384" -> if (isGerman) "Rechnungskorrektur" else "Corrected invoice"
            else -> if (isGerman) "Rechnung" else "Invoice"
        }
}

/** @agent claude-opus-5-5 */
private class Means(val code: String?, val iban: Iban?, val bic: String?)

/** @agent claude-opus-5-5 */
private class Cii(root: Element) : Syntax {
    private val document = root.child("ExchangedDocument")
    private val party = root.child("SupplyChainTradeTransaction", "ApplicableHeaderTradeAgreement", "SellerTradeParty")
    private val settlement = root.child("SupplyChainTradeTransaction", "ApplicableHeaderTradeSettlement")
    override val number: String? = document?.text("ID")
    override val type: String? = document?.text("TypeCode")
    override val name: String? = document?.text("Name")
    override val isGerman: Boolean =
        document?.text("LanguageID")?.startsWith("de", ignoreCase = true) == true ||
            party?.text("PostalTradeAddress", "CountryID") in GERMAN ||
            root
                .text("ExchangedDocumentContext", "GuidelineSpecifiedDocumentContextParameter", "ID")
                ?.contains("xrechnung", ignoreCase = true) == true
    override val created: LocalDate? = document?.text("IssueDateTime", "DateTimeString")?.let(::compact)
    override val seller: String? = party?.text("Name")
    override val payee: String? = settlement?.text("PayeeTradeParty", "Name")
    override val due: LocalDate? =
        settlement?.children("SpecifiedTradePaymentTerms").orEmpty().firstNotNullOfOrNull {
            it.text("DueDateDateTime", "DateTimeString")?.let(::compact)
        }
    override val amount: Amount? =
        settlement
            ?.child("SpecifiedTradeSettlementHeaderMonetarySummation", "DuePayableAmount")
            ?.amount(settlement.text("InvoiceCurrencyCode"))
    override val means: List<Means> =
        settlement?.children("SpecifiedTradeSettlementPaymentMeans").orEmpty().map {
            Means(
                it.text("TypeCode"),
                it.text("PayeePartyCreditorFinancialAccount", "IBANID")?.let(Iban::parse),
                it.text("PayeeSpecifiedCreditorFinancialInstitution", "BICID"),
            )
        }
    override val reference: String? = settlement?.text("PaymentReference")
}

/** @agent claude-opus-5-5 */
private class Ubl(root: Element) : Syntax {
    private val party = root.child("AccountingSupplierParty", "Party")
    private val payments = root.children("PaymentMeans")
    override val number: String? = root.text("ID")
    override val type: String? =
        root.text("InvoiceTypeCode")
            ?: root.text("CreditNoteTypeCode")
            ?: "381".takeIf { root.localName == "CreditNote" }
    override val name: String? = null
    override val isGerman: Boolean =
        party?.text("PostalAddress", "Country", "IdentificationCode") in GERMAN ||
            root.text("CustomizationID")?.contains("xrechnung", ignoreCase = true) == true
    override val created: LocalDate? = root.text("IssueDate")?.let(::date)
    override val seller: String? =
        party?.text("PartyLegalEntity", "RegistrationName") ?: party?.text("PartyName", "Name")
    override val payee: String? =
        root.text("PayeeParty", "PartyName", "Name") ?: root.text("PayeeParty", "PartyLegalEntity", "RegistrationName")
    override val due: LocalDate? =
        (root.text("DueDate") ?: payments.firstNotNullOfOrNull { it.text("PaymentDueDate") })?.let(::date)
    override val amount: Amount? =
        root.child("LegalMonetaryTotal", "PayableAmount")?.amount(root.text("DocumentCurrencyCode"))
    override val means: List<Means> = payments.map {
        Means(
            it.text("PaymentMeansCode"),
            it.text("PayeeFinancialAccount", "ID")?.let(Iban::parse),
            it.text("PayeeFinancialAccount", "FinancialInstitutionBranch", "ID"),
        )
    }
    override val reference: String? = payments.firstNotNullOfOrNull { it.text("PaymentID") }
}

/** @agent claude-opus-5-5 */
private fun document(xml: ByteArray): Document? {
    val text = xml.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    if ("<!DOCTYPE" in text) return null
    val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
    try {
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    } catch (_: ParserConfigurationException) {}
    return try {
        factory.newDocumentBuilder().apply { setErrorHandler(DefaultHandler()) }.parse(InputSource(StringReader(text)))
    } catch (_: SAXException) {
        null
    } catch (_: IOException) {
        null
    }
}

/** @agent claude-opus-5-5 */
private fun Element.children(name: String): List<Element> =
    (0 until childNodes.length).map(childNodes::item).filterIsInstance<Element>().filter { it.localName == name }

/** @agent claude-opus-5-5 */
private fun Element.child(vararg path: String): Element? =
    path.fold(this as Element?) { element, name -> element?.children(name)?.firstOrNull() }

/** @agent claude-opus-5-5 */
private fun Element.text(vararg path: String): String? =
    child(*path)?.textContent?.replace(Regex("""\s+"""), " ")?.trim()?.ifEmpty { null }

/** @agent claude-opus-5-5 */
private fun Element.amount(currency: String?): Amount? {
    val value = text()?.toBigDecimalOrNull() ?: return null
    val code = getAttribute("currencyID").trim().ifEmpty { currency }?.uppercase() ?: "EUR"
    return Amount(value.setScale(2, RoundingMode.HALF_UP).unscaledValue().toLong(), code)
}

/** @agent claude-opus-5-5 */
private fun compact(text: String): LocalDate? =
    text
        .takeIf { it.length == 8 && it.all(Char::isDigit) }
        ?.let { date("${it.take(4)}-${it.substring(4, 6)}-${it.takeLast(2)}") }

/** @agent claude-opus-5-5 */
private fun normal(name: String): String =
    if (name == name.uppercase()) name.lowercase().replaceFirstChar { it.titlecase() } else name
