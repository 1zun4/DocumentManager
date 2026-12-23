package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import net.ccbluex.documentmanager.json
import net.ccbluex.documentmanager.payment.Payment
import net.ccbluex.documentmanager.sorting.Knowledge
import net.ccbluex.documentmanager.sorting.Reading

/** @agent claude-opus-5-6 */
@Serializable
internal data class Paper(
    val letter: String,
    val size: Long,
    val modified: Long,
    val reading: Reading,
    val version: Long,
    val known: Int,
) {
    fun covers(file: Document): Boolean = size == file.size && modified == file.modified
}

/** @agent claude-opus-5-6 */
@ConsistentCopyVisibility
@Serializable
public data class Notes
internal constructor(internal val papers: Map<String, Paper> = emptyMap(), val isAsked: Boolean = false) {
    public fun over(contents: Contents, today: LocalDate): Contents {
        if (papers.isEmpty()) return contents
        val (bare, described) = contents.documents.partition { it.details.isBare }
        val taken = described.mapNotNull { it.details.payment }.flatMap(::traits).toMutableSet()
        val read = bare.mapNotNull { document -> reading(document)?.let { document to it } }
        val shown =
            read
                .sortedByDescending { (_, reading) -> reading.created }
                .associate { (document, reading) ->
                    val traits = reading.payment?.let(::traits).orEmpty()
                    val isRepeated = traits.any { it in taken }
                    taken.addAll(traits)
                    document.id to document.read(reading, today, isAsked, isRepeated)
                }
        val noted = { document: Document -> reading(document)?.let { document.copy(reading = it) } ?: document }
        return contents.copy(documents = contents.documents.map { shown[it.id] ?: noted(it) })
    }

    internal fun reading(document: Document): Reading? = papers[document.id]?.takeIf { it.covers(document) }?.reading

    public companion object {
        public val NONE: Notes = Notes()
    }

    private fun traits(payment: Payment): List<Any> {
        val number = payment.reference.orEmpty().filter { it.isDigit() }
        return listOfNotNull(
            listOf(payment.iban ?: payment.recipient, payment.amount, payment.due).takeIf { payment.due != null },
            listOf(payment.iban ?: payment.recipient, payment.amount, number).takeIf { number.length > 4 },
        )
    }
}

/** @agent claude-opus-5-6 */
public class Readings(private val file: File, private val texts: Texts, private val version: Long) {
    private val looking = Mutex()
    private val storing = Mutex()
    private val state = MutableStateFlow(load())
    private var learned: Learned? = null

    public val notes: StateFlow<Notes> = state.asStateFlow()

    private fun load(): Notes =
        try {
            file.takeIf { it.exists() }?.readText()?.let { json.decodeFromString(Notes.serializer(), it) }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } ?: Notes()

    public suspend fun look(
        contents: Contents,
        today: LocalDate,
        isComplete: Boolean,
        until: TimeMark? = null,
    ): Boolean = looking.withLock {
        withContext(Dispatchers.Default) {
            val letters = texts.letters(contents)
            val isDone = setOf(false, isComplete).all { Look(contents, letters, today, isComplete = it).run(until) }
            val isAnswered = state.value.isAsked || state.value.over(contents, today).doubtful.isEmpty()
            if (isDone && isComplete && isAnswered) asked()
            isDone
        }
    }

    public suspend fun isDue(contents: Contents): Boolean =
        Look(contents, texts.letters(contents), LocalDate.now(), isComplete = true).isDue

    public suspend fun asked() {
        if (state.value.isAsked) return
        state.update { it.copy(isAsked = true) }
        store()
    }

    public suspend fun follow(old: Document, new: Document) {
        val paper = state.value.papers[old.id]?.takeIf { it.covers(old) } ?: return
        put(mapOf(new.id to paper.copy(size = new.size, modified = new.modified)))
        store()
    }

    private fun put(papers: Map<String, Paper>) = state.update { it.copy(papers = it.papers + papers) }

    private suspend fun store() =
        withContext(NonCancellable + Dispatchers.IO) {
            storing.withLock {
                try {
                    file.parentFile?.mkdirs()
                    val part = File("${file.path}.part")
                    part.writeText(json.encodeToString(Notes.serializer(), state.value))
                    part.renameTo(file)
                } catch (_: IOException) {}
            }
        }

    /** @agent claude-opus-5-6 */
    private class Learned(val papers: Int, val knowledge: Knowledge)

    /** @agent claude-opus-5-6 */
    private inner class Look(
        private val contents: Contents,
        private val letters: Map<String, String>,
        private val today: LocalDate,
        private val isComplete: Boolean,
    ) {
        private val papers = contents.documents.filter { it.details.isBare && it.id in letters }
        private val done = mutableMapOf<String, Paper>()
        private var shown = TimeSource.Monotonic.markNow()
        private var stored = TimeSource.Monotonic.markNow()

        val isDue: Boolean
            get() = papers.any(::isDue)

        suspend fun run(until: TimeMark?): Boolean {
            settle()
            val due = papers.filter(::isDue)
            if (due.isEmpty()) return true
            val learned = learn()
            try {
                due.forEach { paper ->
                    currentCoroutineContext().ensureActive()
                    if (until?.hasPassedNow() == true) return false
                    read(paper, learned)
                }
            } finally {
                put(done)
                if (isComplete) this@Readings.learned = null
                store()
            }
            return true
        }

        private fun settle() = state.update { notes ->
            val byLetter = notes.papers.values.associateBy { it.letter }
            val ids = contents.documents.map { it.id }.toSet()
            val moved = papers.mapNotNull { paper ->
                val last = notes.papers[paper.id]
                val letter = letters.getValue(paper.id)
                byLetter[letter]
                    ?.takeIf { last?.letter != letter }
                    ?.let { paper.id to it.copy(size = paper.size, modified = paper.modified) }
            }
            notes.copy(papers = notes.papers.filterKeys { it in ids } + moved)
        }

        private fun isDue(paper: Document): Boolean {
            val last = state.value.papers[paper.id]
            if (last == null || last.letter != letters[paper.id] || last.version != version) return true
            val news = papers.size - last.known
            return isComplete && news != 0 && (papers.size <= 300 || news * 10 > papers.size)
        }

        private suspend fun read(paper: Document, learned: Learned) {
            val key = letters.getValue(paper.id)
            val letter = texts.letter(key) ?: return
            val reading = learned.knowledge.reading(paper, letter, today)
            done[paper.id] = Paper(key, paper.size, paper.modified, reading, version, learned.papers)
            if (shown.elapsedNow() > 1.seconds) {
                put(done)
                shown = TimeSource.Monotonic.markNow()
            }
            if (stored.elapsedNow() > 10.seconds) {
                store()
                stored = TimeSource.Monotonic.markNow()
            }
        }

        private suspend fun learn(): Learned {
            val readings = papers.mapNotNull { paper -> state.value.reading(paper)?.let { paper.id to it } }.toMap()
            learned
                ?.takeIf { !isComplete && readings.size <= it.papers * 5 / 4 + 10 }
                ?.let {
                    return it
                }
            val library =
                contents.documents.map { document ->
                    val text = document.details.text ?: letters[document.id]?.let { texts.letter(it) }?.text
                    document.learned(readings[document.id], text)
                }
            return Learned(readings.size, Knowledge.of(library, isComplete)).also { learned = it }
        }
    }
}
