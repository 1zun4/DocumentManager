package net.ccbluex.documentmanager.archive

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.Writer
import java.text.Normalizer
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import net.ccbluex.documentmanager.json
import net.ccbluex.documentmanager.sorting.Letter
import net.ccbluex.documentmanager.sorting.Transcript

/** @agent claude-opus-5-6 */
@Serializable
internal data class Seen(
    val document: String,
    val name: String,
    val size: Long,
    val modified: Long,
    val tries: Int = 0,
    val isScan: Boolean = false,
    val pages: Int = 0,
    val isRead: Boolean = false,
    val letter: String? = null,
    val edition: Int = 1,
) {
    val isOutdated: Boolean
        get() = isRead && edition < EDITION

    fun covers(file: Document): Boolean = size == file.size && (modified == 0L || modified == file.modified)

    companion object {
        const val EDITION: Int = 2
    }
}

/** @agent claude-opus-5-6 */
public class Unread
internal constructor(
    public val document: Document,
    public val isScan: Boolean,
    public val pages: Int,
    public val isKnown: Boolean,
)

/** @agent claude-opus-5-6 */
public class Texts(private val file: File) {
    private val letters = File("${file.path.removeSuffix(".texts")}.letters")
    private val lock = Mutex()
    private val counter = MutableStateFlow(0)
    private var known: MutableMap<String, Seen>? = null
    private var lines = 0

    private val isGone: Boolean
        get() = lines > 0 && !file.exists()

    public val changes: StateFlow<Int> = counter.asStateFlow()

    public suspend fun follow(contents: Contents): Boolean = access { known ->
        val moved = moved(known, contents)
        val isSettled = moved.isEmpty() && lines <= contents.documents.size * 2 + 100
        val current = if (isSettled) known else tidied(known, contents, moved)
        val news = contents.documents.map(current::latest).filter { current[it.document] != it }
        val again =
            contents.documents
                .filter { it.details.isBare }
                .mapNotNull { current[it.id] }
                .filter { it.isOutdated && it.edition > 0 }
                .map { it.copy(edition = 0) }
        append(current, news + again)
        news.any { !it.isRead } || again.isNotEmpty()
    }

    public suspend fun unread(contents: Contents): List<Unread> = access { known ->
        contents.documents
            .map { it to known.latest(it) }
            .filter { (document, seen) -> !seen.isRead || seen.isOutdated && document.details.isBare }
            .sortedWith(compareBy({ it.second.tries }, { it.second.isScan }, { -it.first.modified }))
            .map { (document, seen) -> Unread(document, seen.isScan, seen.pages, isKnown = seen.isRead) }
    }

    public suspend fun letters(contents: Contents): Map<String, String> = access { known ->
        contents.documents
            .mapNotNull { document ->
                known[document.id]?.takeIf { it.covers(document) }?.letter?.let { document.id to it }
            }
            .toMap()
    }

    public suspend fun letter(key: String): Transcript? =
        withContext(Dispatchers.IO) {
            try {
                json.decodeFromString(Transcript.serializer(), File(letters, key).readText())
            } catch (_: IOException) {
                null
            } catch (_: SerializationException) {
                null
            }
        }

    public suspend fun tried(document: Document): Unit = access { known ->
        val last = known.latest(document)
        val isLost = last.tries >= 2
        val edition = if (isLost) Seen.EDITION else last.edition
        append(known, listOf(last.copy(tries = last.tries + 1, isRead = last.isRead || isLost, edition = edition)))
    }

    public suspend fun giveUp(document: Document): Unit = access { known ->
        append(known, listOf(known.latest(document).copy(tries = 0, isRead = true, edition = Seen.EDITION)))
    }

    public suspend fun keep(
        document: Document,
        text: String,
        isScan: Boolean = false,
        pages: Int = 0,
        letter: Transcript? = null,
    ): Unit = access { known ->
        val last = known.latest(document)
        val key = letter?.let(::store)
        val seen = seen(document).copy(isScan = isScan, pages = pages, isRead = !isScan, letter = key ?: last.letter)
        val earlier = if (last.pages > 0 || last.isOutdated) stored(document.id) else emptyList()
        append(known, listOf(seen), (earlier + items(text)).distinct().joinToString("\t").take(200_000))
        if (key != null) last.letter?.let { File(letters, it).delete() }
    }

    private fun store(letter: Transcript): String? {
        if (isGone) return null
        val key = UUID.randomUUID().toString()
        return try {
            letters.mkdirs()
            val start = letter.copy(text = letter.text.take(Letter.LONGEST))
            File(letters, key).writeText(json.encodeToString(Transcript.serializer(), start))
            key
        } catch (_: IOException) {
            null
        }
    }

    private fun stored(document: String): List<String> {
        var items = emptyList<String>()
        scan(hasText = true) { seen, text -> if (seen.document == document) items = text.orEmpty().split('\t') }
        return items
    }

    public suspend fun search(query: String): Map<String, Set<String>> = access {
        val wanted = searchWords(query).toSet()
        val found = mutableMapOf<String, Set<String>>()
        if (wanted.isNotEmpty()) {
            scan(hasText = true) { seen, text ->
                found[seen.document] = wanted.filter { it in text.orEmpty() }.toSet()
            }
        }
        found
    }

    private suspend fun <T> access(block: (MutableMap<String, Seen>) -> T): T = lock.withLock {
        withContext(Dispatchers.IO) { block(known ?: load()) }
    }

    private fun load(): MutableMap<String, Seen> {
        val loaded = mutableMapOf<String, Seen>()
        lines = 0
        try {
            scan { seen, _ ->
                loaded[seen.document] = seen
                lines++
            }
        } catch (_: IOException) {}
        known = loaded
        return loaded
    }

    private fun append(known: MutableMap<String, Seen>, notes: List<Seen>, words: String? = null) {
        if (notes.isEmpty()) return
        if (!isGone) store(notes, words)
        known += notes.associateBy { it.document }
        lines += notes.size
        counter.update { it + 1 }
    }

    private fun store(notes: List<Seen>, words: String?) {
        try {
            file.parentFile?.mkdirs()
            FileOutputStream(file, true).bufferedWriter().use { out -> notes.forEach { out.write(it, words) } }
        } catch (_: IOException) {}
    }

    private fun tidied(
        known: MutableMap<String, Seen>,
        contents: Contents,
        moved: Map<String, String>,
    ): MutableMap<String, Seen> {
        val ids = contents.documents.associate { it.id to it.id } + moved
        if (isGone || known.keys.count { it in ids } * 2 < known.size) return known
        val part = File("${file.path}.part")
        try {
            val places = mutableMapOf<String, Int>()
            var place = 0
            scan { seen, words -> if (words != null) places[seen.document] = place++ else place++ }
            place = 0
            part.bufferedWriter().use { out ->
                scan { seen, words ->
                    val id = ids[seen.document]
                    val last = known[seen.document]
                    if (places[seen.document] == place++ && id != null && last != null) {
                        out.write(last.copy(document = id), words)
                    }
                }
                known.values.filter { it.document in ids && it.document !in places }.forEach { out.write(it, null) }
            }
            if (!part.renameTo(file)) throw IOException("Can't replace ${file.name}")
        } catch (_: IOException) {
            return known
        } finally {
            part.delete()
        }
        counter.update { it + 1 }
        return load().also { left ->
            val needed = left.values.mapNotNull { it.letter }.toSet()
            letters.listFiles().orEmpty().filterNot { it.name in needed }.forEach { it.delete() }
        }
    }

    private inline fun scan(hasText: Boolean = false, each: (Seen, String?) -> Unit) {
        if (!file.exists()) return
        file.useLines { lines ->
            lines.forEach { line ->
                val note = line.substringAfterLast('\t')
                val text = if (note.length < line.length) line.dropLast(note.length + 1) else null
                if (text != null || !hasText) parse(note)?.let { each(it, text) }
            }
        }
    }

    private fun parse(note: String): Seen? =
        try {
            if (note.isEmpty()) null else json.decodeFromString(Seen.serializer(), note)
        } catch (_: SerializationException) {
            null
        }
}

/** @agent claude-opus-5-6 */
private fun Writer.write(seen: Seen, words: String?) {
    write("\n")
    words?.let { write("$it\t") }
    write(json.encodeToString(Seen.serializer(), seen))
}

/** @agent claude-opus-5-6 */
private fun seen(document: Document): Seen =
    Seen(
        document = document.id,
        name = document.name,
        size = document.size,
        modified = document.modified,
        isScan = !document.isPdf,
        edition = Seen.EDITION,
    )

/** @agent claude-opus-5-6 */
private fun Map<String, Seen>.latest(document: Document): Seen {
    val last = this[document.id]
    if (last?.covers(document) == true) return last
    val isWhole = document.details.text.orEmpty().length in 1 until Details.LONGEST_TEXT
    return if (last == null && isWhole) seen(document).copy(modified = 0, isRead = true) else seen(document)
}

/** @agent claude-opus-5-6 */
private fun moved(known: Map<String, Seen>, contents: Contents): Map<String, String> {
    val ids = contents.documents.map { it.id }.toSet()
    val lost =
        known.values
            .filter { it.document !in ids && it.isRead && it.tries == 0 }
            .groupBy { Triple(it.name, it.size, it.modified) }
    return contents.documents
        .filter { it.id !in known }
        .groupBy { Triple(it.name, it.size, it.modified) }
        .mapNotNull { (file, new) -> lost[file]?.singleOrNull()?.let { old -> new.singleOrNull()?.let { old to it } } }
        .associate { (old, new) -> old.document to new.id }
}

/** @agent claude-opus-5-6 */
internal fun searchWords(query: String): List<String> =
    searchable(query).split(Regex("""\s+""")).filter { it.isNotEmpty() }

/** @agent claude-opus-5-6 */
private fun searchable(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFC).lowercase().replace(',', '.').replace('\u00A0', ' ')

/** @agent claude-opus-5-6 */
private fun items(text: String): Set<String> {
    val joined = broken.findAll(text).joinToString("\n") { it.groupValues[1] + it.groupValues[2] }
    val items = linkedSetOf<String>()
    searchable("$text\n$joined").split('\n', '\r', '\t').forEach { line ->
        val figures = mutableListOf<String>()
        fun close() {
            if (figures.isNotEmpty()) items += figures.joinToString(" ")
            figures.clear()
        }
        line
            .split(' ')
            .filter { it.isNotEmpty() }
            .forEach { word ->
                if (word.any { it.isDigit() }) {
                    figures += word
                } else {
                    close()
                    items += word
                }
            }
        close()
    }
    return items
}

private val broken = Regex("""(\p{L}+)-[ \t]*\r?\n[ \t]*(\p{Ll}\p{L}*)""")
