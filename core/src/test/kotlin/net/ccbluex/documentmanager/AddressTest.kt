package net.ccbluex.documentmanager

import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.paperless.Paperless
import net.ccbluex.documentmanager.paperless.PaperlessArchive
import net.ccbluex.documentmanager.webdav.WebDav
import okhttp3.OkHttpClient

/** @agent claude-opus-5-6 */
class AddressTest {
    @Test
    fun `completes an address without https`() {
        assertEquals("https://nas.example/dav/", webAddress(" nas.example/dav ").toString())
        assertEquals("http://nas:8080/", webAddress("http://nas:8080//").toString())
    }

    @Test
    fun `a mistyped address is one that nobody answers`() {
        listOf("https://my nas/dav", "ftp://nas/dav", "http://nas:99999", "https://nas:port", "://", "").forEach { text
            ->
            assertFailsWith<UnknownHostException>(text) { WebDav(text, "", "", OkHttpClient()) }
            assertFailsWith<UnknownHostException>(text) { Paperless.baseUrl(text) }
        }
    }

    @Test
    fun `tells a wrong password from an address Paperless does not allow`() = runBlocking {
        FakeServer().use { server ->
            suspend fun failure(reply: FakeServer.Reply): ServiceException {
                server.fallback = { reply }
                return assertFailsWith { Paperless.signIn(server.url, "anna", "secret", OkHttpClient()) }
            }
            val wrong = failure(FakeServer.Reply(400, """{"non_field_errors": ["Unable to log in"]}"""))
            assertEquals(true to null, wrong.isRejectedKey to wrong.refusal)
            val html = mapOf("Content-Type" to "text/html; charset=utf-8")
            val unknown = failure(FakeServer.Reply(400, "<h1>Bad Request (400)</h1>", html))
            assertEquals(false to Refusal.ADDRESS, unknown.isRejectedKey to unknown.refusal)
            val archive = PaperlessArchive(Paperless(server.url, "token", OkHttpClient()), "Paperless")
            assertEquals(Refusal.ADDRESS, assertFailsWith<ServiceException> { archive.load() }.refusal)
        }
    }

    @Test
    fun `tells which addresses others can read along`() {
        val open =
            listOf(
                "http://cloud.example.com/dav",
                "http://paperless.myfritz.net",
                "http://203.0.113.5",
                "http://172.32.0.1",
                "http://100.128.0.1:8000",
                "http://[2001:db8::1]/",
            )
        val fine =
            listOf(
                "https://cloud.example.com/dav",
                "cloud.example.com",
                "http://nas",
                "http://nas.local:8000",
                "http://paperless.fritz.box",
                "http://localhost:8010",
                "http://192.168.1.20/dav",
                "http://172.31.0.1",
                "http://10.0.0.2",
                "http://100.64.0.7",
                "http://nas.tail1234.ts.net",
                "http://[fd12:3456::1]:8000",
                "http://[fe80::1]",
                "http://[::1]",
                "http://192.168.",
                "http://",
            )
        assertEquals(open, (open + fine).filter(::isReadableByOthers))
    }

    @Test
    fun `knows the places in the home network`() {
        val home = listOf("nas", "nas.local/Documents", "192.168.1.20/Haushalt/Papiere", "https://paperless.fritz.box")
        val elsewhere = listOf("https://cloud.example.com/dav", "http://nas.tail1234.ts.net", "203.0.113.7", "")
        assertEquals(home, (home + elsewhere).filter(::isInHomeNetwork))
    }

    @Test
    fun `a stored password only goes where it already went or stays at home`() {
        val kept =
            listOf(
                "https://cloud.example.com/dav" to "https://cloud.example.com/dav",
                "https://cloud.example.com/dav" to "https://Cloud.Example.com:8443/remote.php",
                "http://cloud.example.com" to "https://cloud.example.com",
                "http://nas.tail1234.ts.net" to "https://nas.tail1234.ts.net:5006",
                "http://192.168.1.20/dav" to "http://192.168.1.34/dav",
                "https://192.168.1.20" to "http://10.0.0.2:8010",
                "http://nas" to "http://nas.local:8000",
                "http://nas.local" to "http://192.168.178.5",
                "nas" to "nas.fritz.box",
                "http://[fd12:3456::1]" to "http://[fe80::1]",
            )
        val typed =
            listOf(
                "http://192.168.1.20" to "https://cloud.example.com",
                "http://nas" to "https://nas.example.com",
                "http://nas.local" to "https://nas.local.example.com",
                "https://cloud.example.com" to "http://192.168.1.20",
                "https://cloud.example.com" to "https://cloud.example.org",
                "https://cloud.example.com" to "https://example.com",
                "https://cloud.example.com" to "https://cloud.example.com@example.org",
                "https://cloud.example.com" to "http://cloud.example.com",
                "http://cloud.example.com" to "http://cloud.example.com:8080",
                "http://192.168.1.20" to "https://nas.tail1234.ts.net",
                "http://192.168.1.20" to "http://3405803783",
                "http://192.168.1.20" to "http://203.0.113",
                "http://192.168.1.20" to "http://my nas",
                "http://192.168.1.20" to "",
            )
        assertEquals(kept, (kept + typed).filter { (old, new) -> canKeepPassword(old, new) })
    }
}
