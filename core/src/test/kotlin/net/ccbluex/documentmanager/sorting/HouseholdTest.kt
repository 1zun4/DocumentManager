package net.ccbluex.documentmanager.sorting

import java.time.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** @agent claude-opus-5-6 */
class HouseholdTest {
    private val today = LocalDate.of(2026, 12, 22)

    @Test
    fun atMostOneInTwentyFilledFieldsIsWrong() {
        val findings =
            listOf("library.jsonl", "scans.jsonl", "business.jsonl")
                .flatMap { Evaluation(lines(it), today).findings }
                .flatten()
        assertTrue(findings.count { it.verdict == Verdict.RIGHT } > 600)
        findings
            .filterNot { it.field == "title, same words" || it.field == "title, half the words" }
            .groupBy { it.field }
            .forEach { (field, all) ->
                val wrong = all.filter { it.verdict == Verdict.WRONG }
                val right = all.count { it.verdict == Verdict.RIGHT }
                assertTrue(wrong.size * 19 <= right, "$field: ${wrong.map { "${it.expected} / ${it.found}" }}")
            }
    }

    @Test
    fun papersNobodyDescribedAreReadAsWell() {
        val findings =
            listOf("library.jsonl", "business.jsonl", "shoebox.jsonl")
                .flatMap { Shoebox(lines(it), today, isNamed = { index -> index % 2 == 0 }).looks.last() }
                .groupBy { it.field }
        val fields = listOf("date", "sender", "type", "title, plausible", "iban", "amount", "due", "to pay on arrival")
        fields.forEach { field ->
            val (wrong, others) = findings.getValue(field).partition { it.verdict == Verdict.WRONG }
            val right = others.count { it.verdict == Verdict.RIGHT }
            assertTrue(wrong.size * 19 <= right, "$field: ${wrong.map { "${it.expected} / ${it.found}" }}")
        }
        val bills = findings.getValue("to pay on arrival")
        assertEquals(emptyList(), bills.filter { it.verdict == Verdict.WRONG }.map { "${it.expected} / ${it.found}" })
        assertTrue(bills.count { it.verdict == Verdict.RIGHT } > 45)
        assertTrue(findings.getValue("sender").count { it.verdict == Verdict.RIGHT } > 160)
    }

    @Test
    fun worksWithALibraryThatHasNoTexts() {
        val findings = Evaluation(lines("library.jsonl"), today, hasTexts = false).findings.flatten()
        val filed = findings.filter { it.field in setOf("sender", "project", "type") }
        assertTrue(filed.count { it.verdict == Verdict.RIGHT } > 170)
        assertTrue(filed.count { it.verdict == Verdict.WRONG } < 5)
    }

    @Test
    fun shuffledAndTornTextsNeverFail() {
        val random = Random(1)
        val examples = lines("library.jsonl").map { Example(Json.parseToJsonElement(it).jsonObject) }
        val library = examples.map { it.document }
        repeat(300) {
            val words = examples.random(random).text.orEmpty().split(' ')
            val torn = words.drop(random.nextInt(words.size)).chunked(random.nextInt(1, 9)).shuffled(random)
            val text = torn.joinToString("\n") { it.joinToString(if (random.nextBoolean()) " " else "   ") }
            Letter(text.take(random.nextInt(1, text.length + 1)), today).fill(Draft(listOf(0)), library)
        }
    }

    private fun lines(name: String): List<String> =
        assertNotNull(javaClass.getResourceAsStream("/household/$name")).bufferedReader().readLines()
}
