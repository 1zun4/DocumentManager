package net.ccbluex.documentmanager.sorting

import java.io.File
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.io.path.createTempDirectory
import kotlin.time.Duration
import kotlin.time.DurationUnit
import kotlin.time.measureTimedValue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import net.ccbluex.documentmanager.archive.Contents
import net.ccbluex.documentmanager.archive.Details
import net.ccbluex.documentmanager.archive.Document
import net.ccbluex.documentmanager.archive.Readings
import net.ccbluex.documentmanager.archive.Texts
import net.ccbluex.documentmanager.payment.Payment

/** @agent claude-opus-5-6 */
internal enum class Verdict {
    RIGHT,
    WRONG,
    EMPTY,
    NOTHING,
}

/** @agent claude-opus-5-6 */
internal class Finding(val field: String, val expected: Any?, val found: Any?, val verdict: Verdict) {
    fun by(clue: Clue): Finding = Finding("sender by ${clue.name.lowercase()}", expected, found, verdict)
}

/** @agent claude-opus-5-6 */
internal class Example(private val line: JsonObject) {
    val text: String? = string("text")
    val library: List<Document>? = line["library"]?.jsonArray?.map { Example(it.jsonObject).document }

    private val title = string("title")
    private val date = string("date", "created")?.let(LocalDate::parse)
    private val sender = string("sender", "correspondent")
    private val type = string("type")
    private val payment = value("payment")?.let { json.decodeFromJsonElement<Payment>(it) }
    private val today = string("today")?.let(LocalDate::parse)
    private val project =
        when (val value = value("project")) {
            is JsonArray -> value.map { it.jsonPrimitive.content }
            is JsonPrimitive -> value.content.split('/').map { it.trim() }
            else -> emptyList()
        }.filter { it.isNotEmpty() }

    val document: Document =
        Document(
            id = "$date $sender $title",
            name = "$title.pdf",
            project = project,
            details = Details(title.orEmpty(), date, sender, type, payment, text = text),
        )

    fun findings(library: List<Document>, now: LocalDate): List<Finding> {
        val draft = Letter(text.orEmpty(), today ?: now).fill(Draft(listOf(0)), library)
        val isKnown = library.any { it.details.correspondent == sender }
        val given = draft.title.ifEmpty { null }
        val paid = draft.payment
        val findings =
            listOf(
                "date" to finding("date", date, draft.created),
                "sender" to
                    finding("sender", sender, draft.correspondent) { a, b -> if (isKnown) a == b else isSame(a, b) },
                "project" to finding("project", project.ifEmpty { null }, draft.project) { a, b -> a.startsWith(b) },
                "type" to finding("type", type, draft.type),
                "title" to finding("title, plausible", title, given, ::isPlausible),
                "title" to finding("title, half the words", title, given, ::isHalf),
                "title" to finding("title, same words", title, given) { a, b -> plainWords(a) == plainWords(b) },
                "payment" to finding("iban", payment?.iban, paid?.iban),
                "payment" to finding("amount", payment?.amount, paid?.amount),
                "payment" to finding("reference", payment?.reference, paid?.reference, ::isSameNumber),
                "payment" to finding("due", payment?.due, paid?.due),
                "deadline" to
                    finding(
                        "deadline",
                        string("deadline")?.let(LocalDate::parse),
                        draft.deadline?.reminder(today ?: now),
                    ),
            )
        return known(findings)
    }

    private fun known(findings: List<Pair<String, Finding>>): List<Finding> {
        val synonyms = mapOf("date" to "created", "sender" to "correspondent")
        return findings.filter { (key, _) -> key in line || synonyms[key] in line }.map { it.second }
    }

    fun paper(index: Int, isNamed: Boolean): Document =
        Document("$index", if (isNamed) "$title.pdf" else "Scan_%04d.pdf".format(index), project)

    fun claim(reading: Reading, now: LocalDate): Any? =
        (reading.payment ?: reading.proposed)?.takeIf {
            "payment" !in line && reading.copy(payment = it).isOpen(date?.plusDays(3) ?: now)
        }

    fun sender(name: String): Finding? =
        findings(Reading(correspondent = name), isNamed = true, LocalDate.MIN).firstOrNull {
            it.field.startsWith("sender")
        }

    fun findings(reading: Reading, isNamed: Boolean, now: LocalDate): List<Finding> {
        val paid = reading.payment ?: reading.proposed
        val day = string("deadline")?.let(LocalDate::parse)
        val ahead = reading.deadlines.filter { it.last > (date ?: LocalDate.MIN) }
        val sentence = reading.title.takeUnless { isNamed || it.isEmpty() }
        val own = title.takeUnless { isNamed }
        val arrived = date?.plusDays(3) ?: now
        val bill = payment.takeIf { value("toPay")?.jsonPrimitive?.booleanOrNull != false }
        return known(
            listOf(
                "date" to finding("date", date, reading.created),
                "sender" to
                    finding(
                        if (isPrinted) "sender" else "sender, not printed",
                        sender,
                        reading.correspondent,
                        ::isSame,
                    ),
                "type" to finding("type", type, reading.type) { a, b -> isType(a, b) },
                "title" to finding("title, plausible", own, sentence, ::isPlausible),
                "title" to finding("title, half the words", own, sentence, ::isHalf),
                "payment" to finding("iban", payment?.iban, paid?.iban),
                "payment" to finding("amount", payment?.amount, paid?.amount),
                "payment" to finding("reference", payment?.reference, paid?.reference, ::isSameNumber),
                "payment" to finding("due", payment?.due, paid?.due),
                "payment" to
                    finding(
                        "to pay on arrival",
                        bill?.run { amount to due },
                        paid?.takeIf { reading.copy(payment = it).isOpen(arrived) }?.run { amount to due },
                    ) { (amount, due), (foundAmount, foundDue) ->
                        foundAmount in setOf(null, amount) && foundDue in setOf(null, due)
                    },
                "deadline" to
                    finding("deadline", day, ahead.firstOrNull()?.last) { a, b -> a == b || a == b.minusDays(7) },
                "deadline" to
                    finding("deadline, start page", day, ahead.firstOrNull { it.isPrinted }?.last) { a, b ->
                        a == b || a == b.minusDays(7)
                    },
            )
        )
    }

    private val isPrinted: Boolean by lazy {
        val words = plainWords(text.orEmpty()).toSet()
        nameWords(sender.orEmpty()).filter { it.length >= 4 }.any { word -> words.any { isClose(it, word) } }
    }

    private fun isType(expected: String, found: String): Boolean = plain(found) in plain("$expected $title")

    private fun <T : Any> finding(
        field: String,
        expected: T?,
        found: T?,
        isRight: (T, T) -> Boolean = { a, b -> a == b },
    ): Finding {
        val verdict =
            when {
                found == null -> if (expected == null) Verdict.NOTHING else Verdict.EMPTY
                expected != null && isRight(expected, found) -> Verdict.RIGHT
                else -> Verdict.WRONG
            }
        return Finding(field, expected, found, verdict)
    }

    private fun List<String>.startsWith(path: List<String>): Boolean = path.isNotEmpty() && take(path.size) == path

    private fun isSame(expected: String, found: String): Boolean {
        val (a, b) = plainWords(expected) to plainWords(found)
        return a.containsAll(b) || b.containsAll(a) || a.any { it.length >= 5 && it in b }
    }

    private fun isSameNumber(expected: String, found: String): Boolean {
        val (a, b) = expected.filter { it.isDigit() } to found.filter { it.isDigit() }
        return if (a.length < 4) plainWords(expected) == plainWords(found) else a == b
    }

    private fun isPlausible(expected: String, found: String): Boolean {
        val own = plainWords(expected) + plainWords(type.orEmpty())
        return hasRightNumbers(expected, found) && plainWords(found).any { word -> own.any { isClose(it, word) } }
    }

    private fun isHalf(expected: String, found: String): Boolean {
        val words = plainWords(found)
        val own = plainWords(expected)
        val isGeneric = words.all { word -> (dated + own + plainWords(type.orEmpty())).any { isClose(it, word) } }
        return hasRightNumbers(expected, found) &&
            (isGeneric || own.count { word -> words.any { isClose(it, word) } } * 2 >= own.size)
    }

    private fun hasRightNumbers(expected: String, found: String): Boolean =
        plainWords(found).filter { word -> word.all { it.isDigit() } }.all { it in dated + plainWords(expected) }

    private fun isClose(first: String, second: String): Boolean =
        isAlike(first, second) || minOf(first.length, second.length) >= 5 && (first in second || second in first)

    private val dated: List<String>
        get() {
            val day = date ?: return emptyList()
            val names = listOf(Locale.GERMAN, Locale.ENGLISH).map { day.month.getDisplayName(TextStyle.FULL, it) }
            return names.map(::plain) + "${day.year}" + "%02d".format(day.monthValue)
        }

    private fun value(vararg keys: String): JsonElement? = keys.firstNotNullOfOrNull { key ->
        line[key]?.takeIf { it !is JsonNull }
    }

    private fun string(vararg keys: String): String? = (value(*keys) as? JsonPrimitive)?.contentOrNull?.ifBlank { null }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/** @agent claude-opus-5-6 */
internal class Evaluation(lines: List<String>, now: LocalDate, hasTexts: Boolean = true) {
    private val times = mutableListOf<Duration>()

    val findings: List<List<Finding>>

    init {
        val examples = lines.filter { it.isNotBlank() }.map { Example(Json.parseToJsonElement(it).jsonObject) }
        val letters = examples.filter { it.text != null }
        var library: List<Document>? = null
        findings = examples.mapNotNull { example ->
            library = example.library ?: library
            if (example.text == null) return@mapNotNull null
            val others = library ?: letters.filter { it !== example }.map { it.document }
            val known = if (hasTexts) others else others.map { it.copy(details = it.details.copy(text = null)) }
            val (found, time) = measureTimedValue { example.findings(known, now) }
            times += time
            found
        }
    }

    val table: String
        get() {
            val middle = times.sorted().getOrElse(times.size / 2) { Duration.ZERO }
            val time = middle.toString(DurationUnit.MILLISECONDS, 1)
            return table(findings.flatten()) + "${times.size} letters, $time for one in the middle"
        }
}

/** @agent claude-opus-5-6 */
internal class Shoebox(lines: List<String>, private val today: LocalDate, private val isNamed: (Int) -> Boolean) {
    private val examples =
        lines
            .filter { it.isNotBlank() }
            .map { Example(Json.parseToJsonElement(it).jsonObject) }
            .filter { it.text != null }
    private val papers = Contents(examples.mapIndexed { index, example -> example.paper(index, isNamed(index)) })
    private val folder = createTempDirectory("shoebox").toFile()
    private val texts = Texts(File(folder, "library.texts"))
    private val readings = Readings(File(folder, "library.readings.json"), texts, version = 1)

    val looks: List<List<Finding>>

    val claims: List<Any>

    val deadlines: List<Deadline>

    val clues: Map<Clue, List<Finding>>

    init {
        try {
            runBlocking {
                papers.documents.forEachIndexed { index, paper ->
                    texts.keep(paper, "", letter = Transcript(examples[index].text.orEmpty()))
                }
            }
            val first = look(isComplete = false)
            clues = clues(first)
            val second = look(isComplete = true)
            looks = listOf(first, second).map(::findings)
            claims = second.mapIndexedNotNull { index, reading -> examples[index].claim(reading, today) }
            deadlines = second.flatMap { it.deadlines }.sortedBy { it.last }
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun look(isComplete: Boolean): List<Reading> = runBlocking {
        readings.look(papers, today, isComplete)
        papers.documents.map { readings.notes.value.reading(it) ?: Reading() }
    }

    private fun findings(readings: List<Reading>): List<Finding> = readings.flatMapIndexed { index, reading ->
        examples[index].findings(reading, isNamed(index), today)
    }

    private fun clues(first: List<Reading>): Map<Clue, List<Finding>> {
        val library = papers.documents.mapIndexed { index, paper -> paper.learned(first[index], examples[index].text) }
        val knowledge = Knowledge.of(library, isWhole = true)
        val found =
            papers.documents.mapIndexedNotNull { index, paper ->
                val found = knowledge.sender(paper, Transcript(examples[index].text.orEmpty()), today)
                found?.let { it.clue to examples[index].sender(it.name) }
            }
        return found.mapNotNull { (clue, finding) -> finding?.let { clue to it } }.groupBy({ it.first }, { it.second })
    }
}

/** @agent claude-opus-5-6 */
internal fun table(findings: List<Finding>): String = buildString {
    appendLine("%-24s%8s%8s%8s%8s%10s".format("", "right", "wrong", "empty", "nothing", "wrong"))
    findings
        .groupBy { it.field }
        .forEach { (field, all) ->
            val counts = Verdict.entries.map { verdict -> all.count { it.verdict == verdict } }
            val (right, wrong) = counts
            val share = if (right + wrong == 0) "-" else "%.1f %%".format(100.0 * wrong / (right + wrong))
            appendLine("%-24s%8d%8d%8d%8d%10s".format(field, *counts.toTypedArray(), share))
        }
}

/** @agent claude-opus-5-6 */
private fun show(shoebox: Shoebox, today: LocalDate) {
    shoebox.claims.forEach { System.out.println("CLAIM $it") }
    shoebox.deadlines.forEach { deadline ->
        val time = if (deadline.last < today) "PAST" else "AHEAD"
        val place = if (deadline.isPrinted) "start page" else "letter only"
        System.out.println("$time ${deadline.last}, $place: ${deadline.sentence}")
    }
    shoebox.looks
        .last()
        .filter { it.verdict == Verdict.WRONG || it.verdict == Verdict.EMPTY }
        .forEach { System.out.println("${it.verdict} ${it.field}: ${it.expected} / ${it.found}") }
}

/** @agent claude-opus-5-6 */
fun main(args: Array<String>) {
    val (options, files) = args.partition { it.startsWith("--") }
    val today = options.firstOrNull { it.startsWith("--today=") }?.let { LocalDate.parse(it.substringAfter('=')) }
    val now = today ?: LocalDate.now()
    files.forEach { file ->
        val lines = File(file).readLines()
        if (options.none { it.startsWith("--shoebox") }) {
            System.out.println(Evaluation(lines, now, hasTexts = "--titles-only" !in options).table)
            return@forEach
        }
        val (shoebox, time) = measureTimedValue { Shoebox(lines, now) { "--shoebox=half" in options && it % 2 == 0 } }
        shoebox.looks.forEach { System.out.println(table(it)) }
        System.out.println(table(shoebox.clues.flatMap { (clue, all) -> all.map { it.by(clue) } }))
        System.out.println(
            "${shoebox.claims.size} more called open where the payment isn't known, two looks took $time"
        )
        if ("--show" in options) show(shoebox, now)
    }
}
