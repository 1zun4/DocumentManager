package net.ccbluex.documentmanager.paperless

import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTimedValue
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class PaperlessArchiveLiveTest {
    private val address = System.getenv("PAPERLESS_ARCHIVE_URL")
    private val token = System.getenv("PAPERLESS_ARCHIVE_TOKEN")

    @Test
    fun `reads a real archive without changing it`() =
        runBlocking<Unit> {
            assumeTrue(address != null && token != null, "PAPERLESS_ARCHIVE_URL and _TOKEN are not set")
            val traffic = Traffic()
            val client = OkHttpClient.Builder().readTimeout(120, TimeUnit.SECONDS).eventListener(traffic).build()
            val journal = File.createTempFile("paperless", ".json").apply { delete() }
            fun archive() =
                PaperlessArchive(Paperless(checkNotNull(address), checkNotNull(token), client), "Paperless", journal)
            val archive = archive()
            val contents = traffic.measured("first load") { archive.load() }
            val again = traffic.measured("later load") { archive().load() }
            journal.delete()
            assertEquals(contents, again)
            println("documents=${contents.documents.size} projects=${contents.projects.size}")
            println("top=${contents.projects.filter { it.path.size == 1 }.map { it.label to it.count }}")
            println("unpaid=${contents.unpaid.size} types=${contents.catalog.types.size}")
            assertTrue(contents.documents.isNotEmpty())
            val first = contents.documents.first()
            val pdf = archive.read(first)
            println("read ${first.id} ${pdf.size} bytes, starts with ${pdf.copyOf(5).decodeToString()}")
            val found = archive.search("rechnung", contents)
            println("search rechnung=${found.size}")
        }

    /** @agent claude-opus-5-6 */
    private class Traffic : EventListener() {
        private val calls = AtomicInteger()
        private val bytes = AtomicLong()

        override fun callStart(call: Call) {
            calls.incrementAndGet()
        }

        override fun responseBodyEnd(call: Call, byteCount: Long) {
            bytes.addAndGet(byteCount)
        }

        suspend fun <T> measured(name: String, block: suspend () -> T): T {
            calls.set(0)
            bytes.set(0)
            val (result, took) = measureTimedValue { block() }
            println("$name: $took, ${calls.get()} requests, ${bytes.get()} bytes")
            return result
        }
    }
}
