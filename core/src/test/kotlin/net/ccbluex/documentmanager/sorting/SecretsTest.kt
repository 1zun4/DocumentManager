package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import net.ccbluex.documentmanager.archive.Details

/** @agent claude-opus-5-6 */
class SecretsTest {
    private val details =
        Details(
            title = "Gehaltsabrechnung Hollerbach 11-2026",
            created = LocalDate.of(2026, 11, 27),
            correspondent = "Tischlerei Voßberg",
            type = "Payslip",
        )

    @Test
    fun aBlackedOutNameLeavesTheTitle() {
        val secrets = Secrets("Henning HOLLERBACH,", "Tischlerei Vossberg GmbH Entgeltabrechnung November 2026")
        assertEquals("Gehaltsabrechnung 11-2026", secrets.without(details.title))
        assertEquals(details.copy(title = "Gehaltsabrechnung 11-2026"), secrets.without(details))
    }

    @Test
    fun aBlackedOutSenderAndDateLeaveTheDetails() {
        val secrets = Secrets("Tischlerei Vossberg GmbH den 27. November 2026", "Entgeltabrechnung Hollerbach")
        val kept = secrets.without(details)
        assertNull(kept.correspondent)
        assertNull(kept.created)
        assertEquals("Gehaltsabrechnung Hollerbach", kept.title)
        assertEquals("Payslip", kept.type)
    }

    @Test
    fun whatCanStillBeReadIsNoSecret() {
        val secrets = Secrets("Tischlerei Vossberg 27.11.2026", "Tischlerei Vossberg, 27.11.2026, Hollerbach")
        assertEquals(details, secrets.without(details))
    }

    @Test
    fun aNameWithTwoLettersLeavesTheTitleToo() {
        assertEquals("Vertrag", Secrets("Bo Li", "Vertrag vom 1. Mai").without("Vertrag Bo Li"))
    }

    @Test
    fun aNameWithAnotherEndingLeavesTheTitleToo() {
        val secrets = Secrets("Henning Hollerbach", "Kündigung der Wohnung")
        assertEquals("Kündigung", secrets.without("Hollerbachs Kündigung"))
        assertEquals("Kündigung", secrets.without("Kündigung HOLLERBACH-MEIER"))
        assertEquals("Abrechnung", Secrets("JAEGER, ANKE", "Kontoauszug").without("Abrechnung Jäger"))
    }

    @Test
    fun aMisreadNameLeavesTheTitleToo() {
        listOf("Hoilerbach", "Ho11erbach", "Hollerbaeh", "Holler bach", "HerrHollerbach").forEach { read ->
            assertEquals("Vertrag", Secrets(read, "Kaufvertrag").without("Vertrag Hollerbach"), read)
        }
        assertEquals("Zeugnis", Secrets("lda", "Halbjahr").without("Zeugnis Ida"))
        assertEquals("Vertrag Vossberg", Secrets("Hollerbach", "Kaufvertrag").without("Vertrag Vossberg"))
    }

    @Test
    fun aNameGluedToOtherWordsLeavesTheTitleToo() {
        val secrets = Secrets("Hollerbach, Ida", "Lohn November 2026")
        listOf("LohnHollerbach2026", "lohnhollerbach", "LOHN_HOLLERBACH_11", "ZeugnisIda").forEach { title ->
            assertEquals("", secrets.without(title), title)
        }
    }

    @Test
    fun aWordInsideAnotherIsNoSecret() {
        val payslip = Secrets("Gehalt 3.713,00", "Entgeltabrechnung November 2026")
        assertEquals("Gehaltsabrechnung 11-2026", payslip.without("Gehaltsabrechnung 11-2026"))
    }

    @Test
    fun aNumberLeavesTheTitleHoweverItIsSpaced() {
        val spaced = Secrets("DE38 9105 0070 0004 4102 38", "Kontoauszug 11 vom 30.11.2026")
        assertEquals("Kontoauszug 11", spaced.without("Kontoauszug DE38910500700004410238 11"))
        val whole = Secrets("DE38910500700004410238", "Kontoauszug 11 vom 30.11.2026")
        assertEquals("Kontoauszug 11", whole.without("Kontoauszug DE38 9105 0070 0004 4102 38 11"))
    }

    @Test
    fun aDateLeavesTheTitleHoweverItIsWritten() {
        val secrets = Secrets("geboren am 14.05.1991", "Lebenslauf vom 3. Dezember 2026, seit 1991")
        assertEquals("Lebenslauf", secrets.without("Lebenslauf 14. Mai 1991"))
        assertEquals("Lebenslauf", secrets.without("Lebenslauf 1991-05-14"))
        assertEquals("Lebenslauf 03.12.2026", secrets.without("Lebenslauf 03.12.2026"))
    }

    @Test
    fun shortPiecesOfNumbersDoNotEmptyTheTitle() {
        val secrets = Secrets("DE38 9105 0070 0004 4102 38", "Rechnung")
        assertEquals("Rechnung 38", secrets.without("Rechnung 38"))
        assertEquals("Konto", secrets.without("Konto 9105 4102"))
    }
}
