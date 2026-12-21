package net.ccbluex.documentmanager.paperless

import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assumptions.assumeTrue

/** @agent claude-opus-5-5 */
class PaperlessArchiveLiveTest {
    private val address = System.getenv("PAPERLESS_ARCHIVE_URL")
    private val token = System.getenv("PAPERLESS_ARCHIVE_TOKEN")

    @Test
    fun `reads a real archive without changing it`() =
        runBlocking<Unit> {
            assumeTrue(address != null && token != null, "PAPERLESS_ARCHIVE_URL and _TOKEN are not set")
            val client = OkHttpClient.Builder().readTimeout(120, TimeUnit.SECONDS).build()
            val archive = PaperlessArchive(Paperless(checkNotNull(address), checkNotNull(token), client), "Paperless")
            val started = System.currentTimeMillis()
            val contents = archive.load()
            val took = System.currentTimeMillis() - started
            println("documents=${contents.documents.size} projects=${contents.projects.size} took=${took}ms")
            println("top=${contents.projects.filter { it.path.size == 1 }.map { it.label to it.count }}")
            println("unpaid=${contents.unpaid.size} types=${contents.catalog.types.size}")
            assertTrue(contents.documents.isNotEmpty())
            val first = contents.documents.first()
            val pdf = archive.read(first)
            println("read ${first.id} ${pdf.size} bytes, starts with ${pdf.copyOf(5).decodeToString()}")
            val found = archive.search("rechnung", contents)
            println("search rechnung=${found.size}")
        }
}
