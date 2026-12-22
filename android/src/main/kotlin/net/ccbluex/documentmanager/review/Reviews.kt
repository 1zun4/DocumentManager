package net.ccbluex.documentmanager.review

import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import net.ccbluex.documentmanager.archive.Scans
import net.ccbluex.documentmanager.fill

/** @agent claude-opus-5-6 */
class Reviews(filesDir: File, private val scope: CoroutineScope, private val handedOver: suspend () -> Set<String>) {
    private val root = File(filesDir, "reviews").apply { mkdirs() }
    private val earlier = root.listFiles().orEmpty().toList() + listOfNotNull(orphans(File(filesDir, "scans")))
    private val state = MutableStateFlow<Map<String, Review>>(emptyMap())
    private val loading =
        scope.async(Dispatchers.IO) { load().also { kept -> state.update { started -> kept + started } } }

    private val full = MutableStateFlow(false)

    val unfinished: StateFlow<Map<String, Review>> = state.asStateFlow()

    val isFull: StateFlow<Boolean> = full.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            var stored = loading.await()
            state.collectLatest { reviews ->
                do {
                    stored = reviews.filter { (id, review) -> stored[id] == review || write(id, review) }
                    full.value = stored.size < reviews.size
                    if (full.value) delay(3.seconds)
                } while (full.value)
            }
        }
    }

    suspend fun items(): List<Item> {
        loading.await()
        return state.value.values.flatMap { it.items }
    }

    suspend fun find(id: String): Review? {
        loading.await()
        return state.value[id]
    }

    fun holds(scans: Scans): Boolean = state.value.values.any { Scans(it.inbox, it.received) == scans }

    fun folder(id: String): File = File(root, id)

    fun start(review: Review): String {
        val id = UUID.randomUUID().toString()
        folder(id).mkdirs()
        val started = review.copy(arrivals = take(id, review.arrivals), started = System.currentTimeMillis())
        state.update { it + (id to started) }
        return id
    }

    fun take(id: String, arrivals: List<Arrival>): List<Arrival> = arrivals.map { arrival ->
        if (arrival.file.isEmpty()) return@map arrival
        val from = File(arrival.file)
        val name = if (arrival.isPage) "${UUID.randomUUID()}.jpg" else "${UUID.randomUUID()}/${from.name}"
        val to = File(folder(id), name)
        to.parentFile?.mkdirs()
        if (from.renameTo(to)) arrival.copy(file = name) else arrival
    }

    fun keep(id: String, review: Review) = state.update { if (id in it) it + (id to review) else it }

    fun remove(id: String) {
        state.update { it - id }
        val gone = File(root, ".$id")
        folder(id).renameTo(gone)
        scope.launch(Dispatchers.IO) { gone.deleteRecursively() }
    }

    private fun orphans(folder: File): File? {
        val adopted = folder(UUID.randomUUID().toString())
        return adopted.takeIf { !folder.list().isNullOrEmpty() && folder.renameTo(adopted) }
    }

    private suspend fun load(): Map<String, Review> {
        val gone = handedOver()
        val reviews = earlier.filterNot { it.name.startsWith(".") }.associate { it.name to left(it, gone) }
        val kept = reviews.filterValues { !it.isEmpty }
        earlier.filterNot { it.name in kept }.forEach { it.deleteRecursively() }
        return kept
    }

    private fun left(folder: File, gone: Set<String>): Review {
        val review = read(folder)
        return review.without(gone).also { if (it != review) write(folder.name, it) }
    }

    private fun read(folder: File): Review =
        try {
            format.decodeFromString(Review.serializer(), File(folder, STATE).readText())
        } catch (_: IOException) {
            found(folder)
        } catch (_: SerializationException) {
            found(folder)
        }

    private fun found(folder: File): Review {
        val files =
            folder
                .walk()
                .filter { it.isFile && it.parentFile?.name != PAGES && it.name != STATE && it.extension != "part" }
                .sortedBy { it.lastModified() }
        val arrivals = files.map { Arrival(it.relativeTo(folder).path) }.toList()
        return Review(arrivals = arrivals, started = folder.lastModified())
    }

    private fun write(id: String, review: Review): Boolean =
        try {
            val text = format.encodeToString(Review.serializer(), review)
            File(folder(id), STATE).fill { it.writeText(text) }
            true
        } catch (_: IOException) {
            false
        }

    companion object {
        const val PAGES: String = "pages"
        private const val STATE = "review.json"
        private val format = Json { ignoreUnknownKeys = true }
    }
}
