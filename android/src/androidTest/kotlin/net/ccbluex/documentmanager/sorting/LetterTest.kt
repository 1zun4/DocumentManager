package net.ccbluex.documentmanager.sorting

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.LocalDate
import kotlin.test.assertEquals
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.payment.Amount
import org.junit.Test
import org.junit.runner.RunWith

/** @agent claude-opus-5-6 */
@RunWith(AndroidJUnit4::class)
class LetterTest {
    @Test
    fun patternsWorkOnAndroid() {
        val text =
            """
            Wasserverband Musterstadt
            Wasserverband Musterstadt · Klärwerkstraße 8 · 43711 Musterstadt
            Frau
            Erika Muster   Datum   3. Dezember 2026
            Teichstraße 2
            43712 Musterstadt
            Bescheid über Wassergebühren für das Jahr 2025
            Sehr geehrte Frau Muster,
            Nachzahlung   1.111,01 €
            Bitte überweisen Sie den Betrag innerhalb von 14 Tagen auf IBAN DE89 3704 0044 0532 0130 00.
            Gegen diesen Bescheid kann innerhalb eines Monats nach Bekanntgabe Widerspruch erhoben werden.
            """
                .trimIndent()
        val earlier = Details("Wassergebühren 2024", LocalDate.of(2025, 12, 5), "Wasserverband Musterstadt", "Bescheid")
        val library = listOf(Document("1", "1.pdf", listOf("Wasser"), earlier))
        val draft = Letter(text, LocalDate.of(2026, 12, 6)).fill(Draft(listOf(0)), library)
        assertEquals(LocalDate.of(2026, 12, 3), draft.created)
        assertEquals("Wasserverband Musterstadt", draft.correspondent)
        assertEquals("Wassergebühren 2025", draft.title)
        assertEquals("Bescheid", draft.type)
        assertEquals(listOf("Wasser"), draft.project)
        assertEquals(Amount(111101), draft.payment?.amount)
        assertEquals(LocalDate.of(2026, 12, 17), draft.payment?.due)
        assertEquals(LocalDate.of(2026, 12, 27), draft.deadline?.reminder(LocalDate.of(2026, 12, 6)))
    }

    @Test
    fun aLegalNameLeadsToTheBrand() {
        val text = "Nordfunk Netzbetrieb GmbH · Turmallee 8 · 43020 Oberfeldingen\nNordfunk Netzbetrieb GmbH\nStörung"
        val library =
            listOf(Document("1", "1.pdf", details = Details("Tarif", correspondent = "Sternfunk", text = text)))
        val draft = Letter(text, LocalDate.of(2026, 12, 6)).fill(Draft(listOf(0)), library)
        assertEquals("Sternfunk", draft.correspondent)
    }
}
