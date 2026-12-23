package net.ccbluex.documentmanager.scan

import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.FakeServer
import net.ccbluex.documentmanager.ServiceException
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assumptions.assumeTrue

/** @agent claude-opus-5-5 */
class PrinterTest {
    private val capabilities =
        """<?xml version="1.0" encoding="UTF-8"?>
        <scan:ScannerCapabilities xmlns:scan="http://schemas.hp.com/imaging/escl/2011/05/03">
        <scan:Platen><scan:PlatenInputCaps><scan:MaxWidth>2550</scan:MaxWidth><scan:MaxHeight>3300</scan:MaxHeight>
        </scan:PlatenInputCaps></scan:Platen></scan:ScannerCapabilities>"""

    @Test
    fun `runs a scan job and collects its pages`() = runBlocking {
        FakeServer().use { server ->
            var served = 0
            server.route("/eSCL/ScannerCapabilities") { capabilities }
            server.route(
                "/eSCL/ScanJobs",
                status = 201,
                headers = mapOf("Location" to "https://printer:443/eSCL/ScanJobs/7"),
            ) {
                ""
            }
            server.respond("/eSCL/ScanJobs/7/NextDocument") {
                if (served++ == 0) FakeServer.Reply(200, "page") else FakeServer.Reply(404, "")
            }
            val pages = Printer("Epson", server.url + "eSCL", OkHttpClient()).scan()

            assertEquals(1, pages.size)
            assertContentEquals("page".toByteArray(), pages.single())
            val job = server.requests.first { it.method == "POST" }.text
            assertTrue("<pwg:Width>2480</pwg:Width>" in job && "<pwg:Height>3300</pwg:Height>" in job, job)
            assertTrue("<pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat>" in job)
        }
    }

    @Test
    fun `follows a job address without a host`() = runBlocking {
        listOf("/eSCL/ScanJobs/7", "/eSCL/ScanJobs/7/").forEach { place ->
            FakeServer().use { server ->
                var served = 0
                server.route("/eSCL/ScannerCapabilities") { capabilities }
                server.route("/eSCL/ScanJobs", status = 201, headers = mapOf("Location" to place)) { "" }
                server.respond("/eSCL/ScanJobs/7/NextDocument") {
                    if (served++ == 0) FakeServer.Reply(200, "page") else FakeServer.Reply(404, "")
                }
                assertEquals(1, Printer("Epson", server.url + "eSCL", OkHttpClient()).scan().size, place)
            }
        }
    }

    @Test
    fun `reports an answer that isn't from a scanner`() {
        FakeServer().use { server ->
            server.route("/eSCL/ScannerCapabilities") { "<html><body>Log in" }
            assertFailsWith<ServiceException> {
                runBlocking { Printer("Epson", server.url + "eSCL", OkHttpClient()).scan() }
            }
        }
    }

    @Test
    fun `reports a busy scanner`() {
        FakeServer().use { server ->
            server.route("/eSCL/ScannerCapabilities") { capabilities }
            server.route("/eSCL/ScanJobs", status = 409) { "" }
            val error =
                assertFailsWith<ServiceException> {
                    runBlocking { Printer("Epson", server.url + "eSCL", OkHttpClient()).scan() }
                }
            assertEquals(409, error.status)
        }
    }

    @Test
    fun `scans a page on a real printer`() =
        runBlocking<Unit> {
            val address = System.getenv("PRINTER_TEST_URL")
            assumeTrue(address != null, "PRINTER_TEST_URL is not set")
            val pages =
                Printer(
                        "Printer",
                        checkNotNull(address),
                        OkHttpClient.Builder().readTimeout(Duration.ofSeconds(90)).build(),
                    )
                    .scan()
            assertEquals(1, pages.size)
            assertContentEquals(byteArrayOf(0xFF.toByte(), 0xD8.toByte()), pages.single().copyOf(2))
        }
}
