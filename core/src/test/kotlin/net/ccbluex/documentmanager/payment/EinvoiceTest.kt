package net.ccbluex.documentmanager.payment

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** @agent claude-opus-5-5 */
class EinvoiceTest {
    private val zugferd =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <rsm:CrossIndustryInvoice xmlns:rsm="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
            xmlns:qdt="urn:un:unece:uncefact:data:standard:QualifiedDataType:100"
            xmlns:ram="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
            xmlns:udt="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
          <rsm:ExchangedDocumentContext>
            <ram:GuidelineSpecifiedDocumentContextParameter>
              <ram:ID>urn:cen.eu:en16931:2017</ram:ID>
            </ram:GuidelineSpecifiedDocumentContextParameter>
          </rsm:ExchangedDocumentContext>
          <rsm:ExchangedDocument>
            <ram:ID>RE-2026-0042</ram:ID>
            <ram:Name>RECHNUNG</ram:Name>
            <ram:TypeCode>380</ram:TypeCode>
            <ram:IssueDateTime>
              <udt:DateTimeString format="102">20261215</udt:DateTimeString>
            </ram:IssueDateTime>
            <ram:IncludedNote>
              <ram:Content>Vielen Dank für Ihren Auftrag.</ram:Content>
            </ram:IncludedNote>
          </rsm:ExchangedDocument>
          <rsm:SupplyChainTradeTransaction>
            <ram:IncludedSupplyChainTradeLineItem>
              <ram:AssociatedDocumentLineDocument>
                <ram:LineID>1</ram:LineID>
              </ram:AssociatedDocumentLineDocument>
              <ram:SpecifiedTradeProduct>
                <ram:Name>Wartung Heizungsanlage</ram:Name>
              </ram:SpecifiedTradeProduct>
              <ram:SpecifiedLineTradeSettlement>
                <ram:SpecifiedTradeSettlementLineMonetarySummation>
                  <ram:LineTotalAmount>250.00</ram:LineTotalAmount>
                </ram:SpecifiedTradeSettlementLineMonetarySummation>
              </ram:SpecifiedLineTradeSettlement>
            </ram:IncludedSupplyChainTradeLineItem>
            <ram:ApplicableHeaderTradeAgreement>
              <ram:BuyerReference>04011000-12345-34</ram:BuyerReference>
              <ram:SellerTradeParty>
                <ram:Name>
                  Müller &amp; Söhne
                  Haustechnik GmbH
                </ram:Name>
                <ram:PostalTradeAddress>
                  <ram:PostcodeCode>50667</ram:PostcodeCode>
                  <ram:LineOne>Hohe Straße 12</ram:LineOne>
                  <ram:CityName>Köln</ram:CityName>
                  <ram:CountryID>DE</ram:CountryID>
                </ram:PostalTradeAddress>
                <ram:SpecifiedTaxRegistration>
                  <ram:ID schemeID="VA">DE123456789</ram:ID>
                </ram:SpecifiedTaxRegistration>
              </ram:SellerTradeParty>
              <ram:BuyerTradeParty>
                <ram:Name>Erika Mustermann</ram:Name>
              </ram:BuyerTradeParty>
            </ram:ApplicableHeaderTradeAgreement>
            <ram:ApplicableHeaderTradeDelivery/>
            <ram:ApplicableHeaderTradeSettlement>
              <ram:PaymentReference>RE-2026-0042 Kd 4711</ram:PaymentReference>
              <ram:InvoiceCurrencyCode>EUR</ram:InvoiceCurrencyCode>
              <ram:SpecifiedTradeSettlementPaymentMeans>
                <ram:TypeCode>58</ram:TypeCode>
                <ram:Information>SEPA-Überweisung</ram:Information>
                <ram:PayeePartyCreditorFinancialAccount>
                  <ram:IBANID> DE89 3704 0044 0532 0130 00 </ram:IBANID>
                </ram:PayeePartyCreditorFinancialAccount>
                <ram:PayeeSpecifiedCreditorFinancialInstitution>
                  <ram:BICID>COBADEFFXXX</ram:BICID>
                </ram:PayeeSpecifiedCreditorFinancialInstitution>
              </ram:SpecifiedTradeSettlementPaymentMeans>
              <ram:ApplicableTradeTax>
                <ram:CalculatedAmount>47.50</ram:CalculatedAmount>
                <ram:TypeCode>VAT</ram:TypeCode>
                <ram:BasisAmount>250.00</ram:BasisAmount>
                <ram:CategoryCode>S</ram:CategoryCode>
                <ram:RateApplicablePercent>19</ram:RateApplicablePercent>
              </ram:ApplicableTradeTax>
              <ram:SpecifiedTradePaymentTerms>
                <ram:Description>Zahlbar innerhalb von 14 Tagen ohne Abzug bis zum 29.12.2026.</ram:Description>
                <ram:DueDateDateTime>
                  <udt:DateTimeString format="102">20261229</udt:DateTimeString>
                </ram:DueDateDateTime>
              </ram:SpecifiedTradePaymentTerms>
              <ram:SpecifiedTradeSettlementHeaderMonetarySummation>
                <ram:LineTotalAmount>250.00</ram:LineTotalAmount>
                <ram:TaxBasisTotalAmount>250.00</ram:TaxBasisTotalAmount>
                <ram:TaxTotalAmount currencyID="EUR">47.50</ram:TaxTotalAmount>
                <ram:GrandTotalAmount>297.50</ram:GrandTotalAmount>
                <ram:TotalPrepaidAmount>0.00</ram:TotalPrepaidAmount>
                <ram:DuePayableAmount>
                  297.50
                </ram:DuePayableAmount>
              </ram:SpecifiedTradeSettlementHeaderMonetarySummation>
            </ram:ApplicableHeaderTradeSettlement>
          </rsm:SupplyChainTradeTransaction>
        </rsm:CrossIndustryInvoice>
        """
            .trimIndent()

    @Test
    fun `reads a zugferd invoice`() {
        val invoice = Invoice.parse(zugferd.toByteArray())
        assertEquals("Müller & Söhne Haustechnik GmbH", invoice?.seller)
        assertEquals("RE-2026-0042", invoice?.number)
        assertEquals(LocalDate.of(2026, 12, 15), invoice?.created)
        assertEquals("Rechnung RE-2026-0042", invoice?.title)
        assertEquals(
            Payment(
                recipient = "Müller & Söhne Haustechnik GmbH",
                iban = Iban.parse("DE89370400440532013000"),
                bic = "COBADEFFXXX",
                amount = Amount(29750),
                reference = "RE-2026-0042 Kd 4711",
                due = LocalDate.of(2026, 12, 29),
            ),
            invoice?.payment,
        )
    }

    @Test
    fun `reads factur-x under other prefixes and without optional fields`() {
        val xml =
            """
            <CrossIndustryInvoice xmlns="urn:un:unece:uncefact:data:standard:CrossIndustryInvoice:100"
                xmlns:a="urn:un:unece:uncefact:data:standard:ReusableAggregateBusinessInformationEntity:100"
                xmlns:b="urn:un:unece:uncefact:data:standard:UnqualifiedDataType:100">
              <ExchangedDocumentContext>
                <a:GuidelineSpecifiedDocumentContextParameter>
                  <a:ID>urn:factur-x.eu:1p0:basicwl</a:ID>
                </a:GuidelineSpecifiedDocumentContextParameter>
              </ExchangedDocumentContext>
              <ExchangedDocument>
                <a:ID>2026/117</a:ID>
                <a:TypeCode>380</a:TypeCode>
                <a:IssueDateTime><b:DateTimeString format="102">20261130</b:DateTimeString></a:IssueDateTime>
              </ExchangedDocument>
              <SupplyChainTradeTransaction>
                <a:ApplicableHeaderTradeAgreement>
                  <a:SellerTradeParty>
                    <a:Name>Kanzlei Weber</a:Name>
                    <a:PostalTradeAddress><a:CountryID>DE</a:CountryID></a:PostalTradeAddress>
                  </a:SellerTradeParty>
                  <a:BuyerTradeParty><a:Name>Max Mustermann</a:Name></a:BuyerTradeParty>
                </a:ApplicableHeaderTradeAgreement>
                <a:ApplicableHeaderTradeDelivery/>
                <a:ApplicableHeaderTradeSettlement>
                  <a:InvoiceCurrencyCode>eur</a:InvoiceCurrencyCode>
                  <a:PayeeTradeParty><a:Name>Abrechnungsstelle Nord GmbH</a:Name></a:PayeeTradeParty>
                  <a:SpecifiedTradeSettlementPaymentMeans>
                    <a:TypeCode>30</a:TypeCode>
                    <a:PayeePartyCreditorFinancialAccount>
                      <a:IBANID>de02120300000000202051</a:IBANID>
                    </a:PayeePartyCreditorFinancialAccount>
                  </a:SpecifiedTradeSettlementPaymentMeans>
                  <a:SpecifiedTradeSettlementHeaderMonetarySummation>
                    <a:TaxBasisTotalAmount>1000</a:TaxBasisTotalAmount>
                    <a:GrandTotalAmount>1190</a:GrandTotalAmount>
                    <a:DuePayableAmount>1190</a:DuePayableAmount>
                  </a:SpecifiedTradeSettlementHeaderMonetarySummation>
                </a:ApplicableHeaderTradeSettlement>
              </SupplyChainTradeTransaction>
            </CrossIndustryInvoice>
            """
                .trimIndent()
        val invoice = Invoice.parse(xml.toByteArray())
        assertEquals("Rechnung 2026/117", invoice?.title)
        assertEquals(LocalDate.of(2026, 11, 30), invoice?.created)
        assertEquals(
            Payment(
                recipient = "Abrechnungsstelle Nord GmbH",
                iban = Iban.parse("DE02120300000000202051"),
                amount = Amount(119000),
                reference = "2026/117",
            ),
            invoice?.payment,
        )
    }

    private val xrechnung =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <ubl:Invoice xmlns:ubl="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
            xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
            xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
          <cbc:CustomizationID>urn:cen.eu:en16931:2017#compliant#urn:xeinkauf.de:kosit:xrechnung_3.0</cbc:CustomizationID>
          <cbc:ProfileID>urn:fdc:peppol.eu:2017:poacc:billing:01:1.0</cbc:ProfileID>
          <cbc:ID>2026-0815</cbc:ID>
          <cbc:IssueDate>2026-12-01</cbc:IssueDate>
          <cbc:DueDate>2026-12-31</cbc:DueDate>
          <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
          <cbc:Note>Bauvorhaben Nord, Abschnitt 2</cbc:Note>
          <cbc:DocumentCurrencyCode>EUR</cbc:DocumentCurrencyCode>
          <cbc:BuyerReference>991-01234-56</cbc:BuyerReference>
          <cac:AccountingSupplierParty>
            <cac:Party>
              <cbc:EndpointID schemeID="EM">rechnung@example.de</cbc:EndpointID>
              <cac:PartyName><cbc:Name>Muster Bau</cbc:Name></cac:PartyName>
              <cac:PostalAddress>
                <cbc:StreetName>Am Hafen 3</cbc:StreetName>
                <cbc:CityName>Hamburg</cbc:CityName>
                <cbc:PostalZone>20457</cbc:PostalZone>
                <cac:Country><cbc:IdentificationCode>DE</cbc:IdentificationCode></cac:Country>
              </cac:PostalAddress>
              <cac:PartyLegalEntity>
                <cbc:RegistrationName>Muster Bau GmbH &amp; Co. KG</cbc:RegistrationName>
              </cac:PartyLegalEntity>
            </cac:Party>
          </cac:AccountingSupplierParty>
          <cac:AccountingCustomerParty>
            <cac:Party>
              <cac:PartyLegalEntity><cbc:RegistrationName>Stadt Musterstadt</cbc:RegistrationName></cac:PartyLegalEntity>
            </cac:Party>
          </cac:AccountingCustomerParty>
          <cac:PaymentMeans>
            <cbc:PaymentMeansCode name="SEPA credit transfer">58</cbc:PaymentMeansCode>
            <cbc:PaymentID>2026-0815 Bauvorhaben Nord</cbc:PaymentID>
            <cac:PayeeFinancialAccount>
              <cbc:ID>DE02120300000000202051</cbc:ID>
              <cbc:Name>Muster Bau GmbH &amp; Co. KG</cbc:Name>
              <cac:FinancialInstitutionBranch><cbc:ID>BYLADEM1001</cbc:ID></cac:FinancialInstitutionBranch>
            </cac:PayeeFinancialAccount>
          </cac:PaymentMeans>
          <cac:PaymentTerms><cbc:Note>Zahlbar innerhalb 30 Tagen netto</cbc:Note></cac:PaymentTerms>
          <cac:LegalMonetaryTotal>
            <cbc:LineExtensionAmount currencyID="EUR">1000.00</cbc:LineExtensionAmount>
            <cbc:TaxExclusiveAmount currencyID="EUR">1000.00</cbc:TaxExclusiveAmount>
            <cbc:TaxInclusiveAmount currencyID="EUR">1190.00</cbc:TaxInclusiveAmount>
            <cbc:PayableAmount currencyID="EUR">1190.00</cbc:PayableAmount>
          </cac:LegalMonetaryTotal>
          <cac:InvoiceLine>
            <cbc:ID>1</cbc:ID>
            <cbc:LineExtensionAmount currencyID="EUR">1000.00</cbc:LineExtensionAmount>
            <cac:Item><cbc:Name>Erdarbeiten</cbc:Name></cac:Item>
          </cac:InvoiceLine>
        </ubl:Invoice>
        """
            .trimIndent()

    @Test
    fun `reads an xrechnung in ubl`() {
        val invoice = Invoice.parse(xrechnung.toByteArray())
        assertEquals("Muster Bau GmbH & Co. KG", invoice?.seller)
        assertEquals("Rechnung 2026-0815", invoice?.title)
        assertEquals(LocalDate.of(2026, 12, 1), invoice?.created)
        assertEquals(
            Payment(
                recipient = "Muster Bau GmbH & Co. KG",
                iban = Iban.parse("DE02120300000000202051"),
                bic = "BYLADEM1001",
                amount = Amount(119000),
                reference = "2026-0815 Bauvorhaben Nord",
                due = LocalDate.of(2026, 12, 31),
            ),
            invoice?.payment,
        )
    }

    @Test
    fun `words a foreign ubl invoice in english`() {
        val xml =
            """
            <Invoice xmlns="urn:oasis:names:specification:ubl:schema:xsd:Invoice-2"
                xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
                xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
              <cbc:ID>INV-77</cbc:ID>
              <cbc:IssueDate>2026-10-02</cbc:IssueDate>
              <cbc:InvoiceTypeCode>380</cbc:InvoiceTypeCode>
              <cac:AccountingSupplierParty>
                <cac:Party>
                  <cac:PartyName><cbc:Name>Example Supplies B.V.</cbc:Name></cac:PartyName>
                  <cac:PostalAddress><cac:Country><cbc:IdentificationCode>NL</cbc:IdentificationCode></cac:Country></cac:PostalAddress>
                </cac:Party>
              </cac:AccountingSupplierParty>
              <cac:PaymentMeans>
                <cbc:PaymentMeansCode>30</cbc:PaymentMeansCode>
                <cac:PayeeFinancialAccount><cbc:ID>NL91 ABNA 0417 1643 00</cbc:ID></cac:PayeeFinancialAccount>
              </cac:PaymentMeans>
              <cac:LegalMonetaryTotal><cbc:PayableAmount currencyID="EUR">42.5</cbc:PayableAmount></cac:LegalMonetaryTotal>
            </Invoice>
            """
                .trimIndent()
        val invoice = Invoice.parse(xml.toByteArray())
        assertEquals("Invoice INV-77", invoice?.title)
        assertEquals(
            Payment(
                recipient = "Example Supplies B.V.",
                iban = Iban.parse("NL91ABNA0417164300"),
                amount = Amount(4250),
                reference = "INV-77",
            ),
            invoice?.payment,
        )
    }

    @Test
    fun `asks for no payment on credit notes, direct debits and paid invoices`() {
        val credit =
            """
            <CreditNote xmlns="urn:oasis:names:specification:ubl:schema:xsd:CreditNote-2"
                xmlns:cac="urn:oasis:names:specification:ubl:schema:xsd:CommonAggregateComponents-2"
                xmlns:cbc="urn:oasis:names:specification:ubl:schema:xsd:CommonBasicComponents-2">
              <cbc:CustomizationID>urn:cen.eu:en16931:2017#compliant#urn:xeinkauf.de:kosit:xrechnung_3.0</cbc:CustomizationID>
              <cbc:ID>GS-2026-3</cbc:ID>
              <cbc:IssueDate>2026-12-03</cbc:IssueDate>
              <cbc:CreditNoteTypeCode>381</cbc:CreditNoteTypeCode>
              <cac:AccountingSupplierParty>
                <cac:Party><cac:PartyLegalEntity><cbc:RegistrationName>Muster Bau GmbH</cbc:RegistrationName></cac:PartyLegalEntity></cac:Party>
              </cac:AccountingSupplierParty>
              <cac:LegalMonetaryTotal><cbc:PayableAmount currencyID="EUR">50.00</cbc:PayableAmount></cac:LegalMonetaryTotal>
            </CreditNote>
            """
                .trimIndent()
        val creditNote = Invoice.parse(credit.toByteArray())
        assertEquals("Gutschrift GS-2026-3", creditNote?.title)
        assertNull(creditNote?.payment)

        val debit =
            zugferd
                .replace("<ram:TypeCode>58</ram:TypeCode>", "<ram:TypeCode>59</ram:TypeCode>")
                .replace(
                    Regex(
                        "<ram:PayeePartyCreditorFinancialAccount>.*?</ram:PayeePartyCreditorFinancialAccount>",
                        RegexOption.DOT_MATCHES_ALL,
                    ),
                    "",
                )
        assertEquals("Rechnung RE-2026-0042", Invoice.parse(debit.toByteArray())?.title)
        assertNull(Invoice.parse(debit.toByteArray())?.payment)

        val paid =
            zugferd.replace(
                Regex("<ram:DuePayableAmount>\\s*297.50\\s*</ram:DuePayableAmount>"),
                "<ram:DuePayableAmount>0.00</ram:DuePayableAmount>",
            )
        assertEquals("RE-2026-0042", Invoice.parse(paid.toByteArray())?.number)
        assertNull(Invoice.parse(paid.toByteArray())?.payment)
    }

    @Test
    fun `reads a byte order mark`() {
        assertEquals("RE-2026-0042", Invoice.parse("\uFEFF$zugferd".toByteArray())?.number)
    }

    @Test
    fun `ignores everything that is not an e-invoice`() {
        val escl = """<scan:ScannerCapabilities xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03"/>"""
        val zugferd1 = """<rsm:CrossIndustryDocument xmlns:rsm="urn:ferd:CrossIndustryDocument:invoice:1p0"/>"""
        listOf(escl, zugferd1, "<html><body>Rechnung</body></html>", "%PDF-1.7", "", "<Invoice>").forEach {
            assertNull(Invoice.parse(it.toByteArray()), it)
        }
    }

    @Test
    fun `refuses doctypes and external entities`() {
        val entity =
            zugferd
                .replaceFirst(
                    "<rsm:CrossIndustryInvoice",
                    """
                    |<!DOCTYPE rsm:CrossIndustryInvoice [<!ENTITY secret SYSTEM "file:///etc/hostname">]>
                    |<rsm:CrossIndustryInvoice
                    """
                        .trimMargin(),
                )
                .replace("RE-2026-0042</ram:ID>", "&secret;</ram:ID>")
        assertNull(Invoice.parse(entity.toByteArray()))
    }
}
