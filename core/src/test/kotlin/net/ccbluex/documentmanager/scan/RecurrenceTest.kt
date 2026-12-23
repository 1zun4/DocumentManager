package net.ccbluex.documentmanager.scan

import kotlin.test.Test
import kotlin.test.assertEquals

/** @agent claude-opus-5-6 */
class RecurrenceTest {
    private fun page(vararg lines: String): List<PlacedWord> = lines.flatMapIndexed { row, line ->
        var x = 50f
        line.split(' ').map { word ->
            val area = Area(x, row * 20f, x + word.length * 6f, row * 20f + 12f)
            x = area.right + 4f
            PlacedWord(word, area)
        }
    }

    private fun over(page: List<PlacedWord>, vararg words: String): List<Area> =
        page.filter { it.text in words }.map { it.area }.take(words.size)

    private fun found(pages: Map<Int, List<PlacedWord>>, boxes: Map<Int, List<Area>>) =
        recurrences(pages, boxes).associate { it.text to it.places.mapValues { (_, areas) -> areas.size } }

    @Test
    fun findsTheAccountNumberInTheFooterOfThePageAfter() {
        val first = page("Überwiesen auf IBAN DE38 9105 0070 0004 4102 38, Sparbank")
        val second = page("Seite 2", "Konto: DE38910500700004410238 BIC TESTDE01")
        val boxes = mapOf(0 to over(first, "DE38", "9105", "0070", "0004", "4102", "38,"))
        val recurrence = recurrences(mapOf(0 to first, 1 to second), boxes).single()
        assertEquals("DE38 9105 0070 0004 4102 38", recurrence.text)
        assertEquals(mapOf(1 to over(second, "DE38910500700004410238")), recurrence.places)
    }

    @Test
    fun findsItWhenTheWholeLineWasCovered() {
        val first = page("Überwiesen auf IBAN DE38 9105 0070 0004 4102 38, Sparbank Wiesenbrück")
        val second = page("Bitte überwiesen Sie auf IBAN DE38 9105 0070 0004 4102 38 den Betrag")
        val boxes = mapOf(0 to first.map { it.area })
        assertEquals(
            mapOf("IBAN DE38 9105 0070 0004 4102 38" to mapOf(1 to 1)),
            found(mapOf(0 to first, 1 to second), boxes),
        )
    }

    @Test
    fun findsTheNameInTheGreetingOnTheSamePage() {
        val letter = page("Henning Hollerbach", "Rohrdommelweg 14", "Sehr geehrter Herr Hollerbach,", "vielen Dank")
        val boxes = mapOf(0 to over(letter, "Henning", "Hollerbach"))
        assertEquals(mapOf("Hollerbach" to mapOf(0 to 1)), found(mapOf(0 to letter), boxes))
    }

    @Test
    fun findsBothTenantsBelowTheContract() {
        val first = page("Svenja Hollerbach und Henning Hollerbach, zurzeit wohnhaft Möwensteig 3, 43100 Hafenstedt")
        val second = page("Die Mieter wohnen im Möwensteig 3", "Svenja Hollerbach", "Henning Hollerbach")
        assertEquals(
            mapOf(
                "Möwensteig 3" to mapOf(1 to 1),
                "Svenja Hollerbach" to mapOf(1 to 1),
                "Henning Hollerbach" to mapOf(1 to 1),
            ),
            found(mapOf(0 to first, 1 to second), mapOf(0 to first.map { it.area })),
        )
    }

    @Test
    fun findsTheSurnameInTheGreetingToTwoPeople() {
        val letter =
            page(
                "Svenja und Henning Hollerbach",
                "Sehr geehrte Frau Hollerbach, sehr geehrter Herr Hollerbach,",
                "Ihre Schreiben an svenja.hollerbach@post.example haben wir",
            )
        val boxes = mapOf(0 to letter.take(4).map { it.area })
        assertEquals(
            mapOf("Hollerbach" to mapOf(0 to 3), "Svenja" to mapOf(0 to 1)),
            found(mapOf(0 to letter), boxes),
        )
    }

    @Test
    fun findsTheEmailAddressInTheFooter() {
        val first = page("Fragen bitte an svenja.hollerbach@post.example oder per Post")
        val second = page("svenja.hollerbach@post.example", "info@post.example", "Fragen per Post")
        assertEquals(
            mapOf("svenja.hollerbach@post.example" to mapOf(1 to 1)),
            found(mapOf(0 to first, 1 to second), mapOf(0 to first.map { it.area })),
        )
    }

    @Test
    fun findsASurnameThatIsAnOrdinaryWordToo() {
        val letter = page("Svenja und Peter Klein", "Liebe Frau Klein,", "ein klein wenig Geduld")
        val boxes = mapOf(0 to letter.take(4).map { it.area })
        assertEquals(mapOf("Klein" to mapOf(0 to 1)), found(mapOf(0 to letter), boxes))
    }

    @Test
    fun findsTheNameWithAnotherEndingOrAWrongLetter() {
        val letter = page("Henning Hollerbach", "Hollerbachs Wohnung", "Herr Hoilerbach und Herr Hallmann")
        val boxes = mapOf(0 to over(letter, "Henning", "Hollerbach"))
        assertEquals(
            mapOf("Hollerbachs" to mapOf(0 to 1), "Hoilerbach" to mapOf(0 to 1)),
            found(mapOf(0 to letter), boxes),
        )
    }

    @Test
    fun findsTheNameWithoutItsUmlaut() {
        val first = page("Anke Jäger")
        val second = page("KONTOINHABER JAEGER")
        assertEquals(
            mapOf("JAEGER" to mapOf(1 to 1)),
            found(mapOf(0 to first, 1 to second), mapOf(0 to first.map { it.area })),
        )
    }

    @Test
    fun findsTheSameAmountInOtherRows() {
        val payslip = page("Gesamtbrutto 3.713,00", "Lohnsteuer 3.713,00 -476,75", "Summe 13.713,00")
        val boxes = mapOf(0 to listOf(payslip[1].area))
        assertEquals(mapOf("3.713,00" to mapOf(0 to 1)), found(mapOf(0 to payslip), boxes))
    }

    @Test
    fun findsNamesWithTwoLetters() {
        val letter = page("Bo Li", "Sehr geehrter Herr Li,", "Bo Li ist li und bo nicht")
        val boxes = mapOf(0 to letter.take(2).map { it.area })
        assertEquals(mapOf("Li" to mapOf(0 to 1), "Bo Li" to mapOf(0 to 1)), found(mapOf(0 to letter), boxes))
    }

    @Test
    fun aNameAcrossTwoLinesIsOnePlace() {
        val first = page("Henning Hollerbach")
        val second = page("Der Mieter Henning", "Hollerbach zahlt pünktlich")
        val place = recurrences(mapOf(0 to first, 1 to second), mapOf(0 to first.map { it.area })).single()
        assertEquals("Henning Hollerbach", place.text)
        assertEquals(2, place.places.getValue(1).size)
    }

    @Test
    fun ordinaryWordsAndYearsStayQuiet() {
        val first = page("Wir überweisen den Betrag am Ende des Monats auf Ihr Konto", "November 2026", "4 / 1,0")
        val second = page("Den Betrag überweisen Sie auf das Konto am Ende", "Stand 2026", "Klasse 4 von 1,0")
        val boxes = mapOf(0 to first.map { it.area }.filter { it != first[12].area })
        assertEquals(emptyMap(), found(mapOf(0 to first, 1 to second), boxes))
    }

    @Test
    fun placesThatAreCoveredAlreadyAreNotNamedAgain() {
        val first = page("Henning Hollerbach")
        val second = page("Herr Hollerbach")
        val boxes = mapOf(0 to first.map { it.area }, 1 to over(second, "Hollerbach"))
        assertEquals(emptyMap(), found(mapOf(0 to first, 1 to second), boxes))
        assertEquals(
            listOf("Henning", "Hollerbach", "Hollerbach"),
            hidden(mapOf(0 to first, 1 to second), boxes).map { it.text },
        )
    }
}
