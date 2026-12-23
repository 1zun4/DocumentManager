package net.ccbluex.documentmanager.webdav

import java.io.IOException
import java.time.Instant
import kotlin.io.path.createTempFile
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import net.ccbluex.documentmanager.FakeServer
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.archive.Entry
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
class WebDavTest {
    private val nextcloud =
        """<?xml version="1.0"?>
<d:multistatus xmlns:d="DAV:" xmlns:s="http://sabredav.org/ns" xmlns:oc="http://owncloud.org/ns" xmlns:nc="http://nextcloud.org/ns"><d:response><d:href>/remote.php/dav/files/alice@example.com/Documents/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:getlastmodified>Sun, 20 Dec 2026 18:04:51 GMT</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat><d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response><d:response><d:href>/remote.php/dav/files/alice@example.com/Documents/Steuer%202026%20(Belege)/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype><d:getlastmodified>Sat, 19 Dec 2026 10:00:00 GMT</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat><d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response><d:response><d:href>/remote.php/dav/files/alice@example.com/Documents/2026-12-03%20Telekom%20-%20Rechnung%20%231%20%2b%2050%25%20%26%20M%c3%bcller.pdf</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>48213</d:getcontentlength><d:getlastmodified>Thu, 03 Dec 2026 09:12:44 GMT</d:getlastmodified></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""

    private val apache =
        """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:" xmlns:ns0="DAV:">
<D:response xmlns:lp1="DAV:" xmlns:lp2="http://apache.org/dav/props/">
<D:href>/dav/Documents/Belege%202026/</D:href>
<D:propstat>
<D:prop>
<lp1:resourcetype><D:collection/></lp1:resourcetype>
<lp1:getlastmodified>Mon, 21 Dec 2026 07:30:00 GMT</lp1:getlastmodified>
</D:prop>
<D:status>HTTP/1.1 200 OK</D:status>
</D:propstat>
<D:propstat>
<D:prop>
<getcontentlength xmlns="DAV:"/>
</D:prop>
<D:status>HTTP/1.1 404 Not Found</D:status>
</D:propstat>
</D:response>
<D:response xmlns:lp1="DAV:" xmlns:lp2="http://apache.org/dav/props/">
<D:href>/dav/Documents/Belege%202026/M%c3%bcller%20&amp;%20S%c3%b6hne%20+%20Co.pdf</D:href>
<D:propstat>
<D:prop>
<lp1:resourcetype/>
<lp1:getcontentlength>1024</lp1:getcontentlength>
<lp1:getlastmodified>Mon, 21 Dec 2026 07:31:02 GMT</lp1:getlastmodified>
</D:prop>
<D:status>HTTP/1.1 200 OK</D:status>
</D:propstat>
</D:response>
</D:multistatus>
"""

    private val wsgidav =
        """<?xml version="1.0" encoding="utf-8" ?>
<ns0:multistatus xmlns:ns0="DAV:"><ns0:response><ns0:href>/remote.php/dav/files/test/Documents/</ns0:href><ns0:propstat><ns0:prop><ns0:resourcetype><ns0:collection /></ns0:resourcetype><ns0:getlastmodified>Mon, 21 Dec 2026 04:39:23 GMT</ns0:getlastmodified></ns0:prop><ns0:status>HTTP/1.1 200 OK</ns0:status></ns0:propstat><ns0:propstat><ns0:prop><ns0:getcontentlength /></ns0:prop><ns0:status>HTTP/1.1 404 Not Found</ns0:status></ns0:propstat></ns0:response><ns0:response><ns0:href>/remote.php/dav/files/test/Documents/Sub%20Folder/</ns0:href><ns0:propstat><ns0:prop><ns0:resourcetype><ns0:collection /></ns0:resourcetype><ns0:getlastmodified>Mon, 21 Dec 2026 04:39:23 GMT</ns0:getlastmodified></ns0:prop><ns0:status>HTTP/1.1 200 OK</ns0:status></ns0:propstat><ns0:propstat><ns0:prop><ns0:getcontentlength /></ns0:prop><ns0:status>HTTP/1.1 404 Not Found</ns0:status></ns0:propstat></ns0:response><ns0:response><ns0:href>/remote.php/dav/files/test/Documents/M%C3%BCller%20%26%20S%C3%B6hne%20%231%20%2B%2050%25.txt</ns0:href><ns0:propstat><ns0:prop><ns0:resourcetype /><ns0:getcontentlength>5</ns0:getcontentlength><ns0:getlastmodified>Mon, 21 Dec 2026 04:39:23 GMT</ns0:getlastmodified></ns0:prop><ns0:status>HTTP/1.1 200 OK</ns0:status></ns0:propstat></ns0:response></ns0:multistatus>"""

    @Test
    fun `reads a Nextcloud listing`() {
        val root = "https://cloud.example.com/remote.php/dav/files/alice%40example.com/Documents/".toHttpUrl()

        assertEquals(
            listOf(
                Entry("", 0, millis("2026-12-20T18:04:51Z"), isFolder = true),
                Entry("Steuer 2026 (Belege)", 0, millis("2026-12-19T10:00:00Z"), isFolder = true),
                Entry("2026-12-03 Telekom - Rechnung #1 + 50% & Müller.pdf", 48213, millis("2026-12-03T09:12:44Z")),
            ),
            entries(nextcloud.toByteArray(), root, root),
        )
    }

    @Test
    fun `reads an Apache listing`() {
        val root = "http://nas.local/dav/Documents/".toHttpUrl()

        assertEquals(
            listOf(
                Entry("Belege 2026", 0, millis("2026-12-21T07:30:00Z"), isFolder = true),
                Entry("Belege 2026/Müller & Söhne + Co.pdf", 1024, millis("2026-12-21T07:31:02Z")),
            ),
            entries(apache.toByteArray(), url(root, "Belege 2026", isFolder = true), root),
        )
    }

    @Test
    fun `reads a wsgidav listing`() {
        val root = "http://127.0.0.1:8484/remote.php/dav/files/test/Documents/".toHttpUrl()
        val modified = millis("2026-12-21T04:39:23Z")

        assertEquals(
            listOf(
                Entry("", 0, modified, isFolder = true),
                Entry("Sub Folder", 0, modified, isFolder = true),
                Entry("Müller & Söhne #1 + 50%.txt", 5, modified),
            ),
            entries(wsgidav.toByteArray(), root, root),
        )
    }

    @Test
    fun `reads absolute and relative addresses and drops foreign ones`() {
        val root = "https://dav.example.com/files/Documents/".toHttpUrl()
        val multistatus =
            """<d:multistatus xmlns:d="DAV:">
            <d:response><d:href>https://dav.example.com/files/Documents/a.pdf</d:href></d:response>
            <d:response><d:href>b%20c.pdf</d:href></d:response>
            <d:response><d:href>/files/Documents/Sub/deep.pdf</d:href></d:response>
            <d:response><d:href>/files/Other/x.pdf</d:href></d:response>
            <d:response><d:href>/files/Documents/../Other/y.pdf</d:href></d:response>
            <d:response><d:href>/files/Documents/evil%2Fname.pdf</d:href></d:response>
            </d:multistatus>"""

        assertEquals(
            listOf("a.pdf", "b c.pdf", "Sub/deep.pdf"),
            entries(multistatus.toByteArray(), root, root).map { it.path },
        )
    }

    @Test
    fun `refuses a listing with a document type`() {
        val secret = createTempFile().apply { writeText("secret") }
        val multistatus =
            """<?xml version="1.0"?><!DOCTYPE d [<!ENTITY x SYSTEM "${secret.toUri()}">]>
            <d:multistatus xmlns:d="DAV:"><d:response><d:href>/&x;</d:href></d:response></d:multistatus>"""
        val root = "https://dav.example.com/".toHttpUrl()

        assertFailsWith<IOException> { entries(multistatus.toByteArray(), root, root) }
        assertFailsWith<IOException> { entries("<html>".toByteArray(), root, root) }
    }

    @Test
    fun `encodes every path segment`() {
        val root = "https://cloud.example.com/remote.php/dav/files/alice%40example.com/Documents/".toHttpUrl()

        assertEquals(
            "https://cloud.example.com/remote.php/dav/files/alice%40example.com/Documents/" +
                "M%C3%BCller%20&%20S%C3%B6hne/Rechnung%20%231%20+%2050%25.pdf",
            url(root, "Müller & Söhne/Rechnung #1 + 50%.pdf").toString(),
        )
        assertEquals("${root}Steuer%202026/", url(root, "Steuer 2026", isFolder = true).toString())
        assertEquals(root, url(root, ""))
        assertFailsWith<IOException> { url(root, "../secret.pdf") }
        assertFailsWith<IOException> { url(root, "a//b.pdf") }
        assertFailsWith<IOException> { url(root, "./a.pdf") }
    }

    @Test
    fun `creates each missing parent folder`() {
        FakeServer().use { server ->
            var attempts = 0
            server.respond("/dav/Steuer 2026/Belege/") {
                FakeServer.Reply(if (attempts++ == 0) 409 else 201, "")
            }
            server.respond("/dav/Steuer 2026/") { FakeServer.Reply(201, "") }
            runBlocking {
                WebDav(server.url + "dav", "alice", "geheim", OkHttpClient()).createFolder("Steuer 2026/Belege")
            }

            assertEquals(
                listOf(
                    "MKCOL /dav/Steuer%202026/Belege/",
                    "MKCOL /dav/Steuer%202026/",
                    "MKCOL /dav/Steuer%202026/Belege/",
                ),
                server.requests.map { "${it.method} ${it.uri}" },
            )
            assertEquals(Credentials.basic("alice", "geheim"), server.requests.first().headers["authorization"])
        }
    }

    @Test
    fun `moves a file without overwriting`() {
        FakeServer().use { server ->
            server.respond("/dav/a.pdf") { request ->
                if (request.method == "PROPFIND") {
                    FakeServer.Reply(207, file("/dav/a.pdf"))
                } else {
                    FakeServer.Reply(201, "")
                }
            }
            runBlocking {
                WebDav(server.url + "dav/", "alice", "geheim", OkHttpClient()).move("a.pdf", "Archiv/ä #1.pdf")
            }

            val (propfind, move) = server.requests
            assertEquals("0", propfind.headers["depth"])
            assertEquals("MOVE", move.method)
            assertEquals("${server.url}dav/Archiv/%C3%A4%20%231.pdf", move.headers["destination"])
            assertEquals("F", move.headers["overwrite"])
        }
    }

    @Test
    fun `tells a refused file from trouble that passes`() {
        FakeServer().use { server ->
            val files = WebDav(server.url + "dav", "alice", "geheim", OkHttpClient())
            val answers =
                mapOf(
                    413 to Refusal.TOO_LARGE,
                    507 to Refusal.FULL,
                    403 to Refusal.NOT_ALLOWED,
                    401 to null,
                    503 to null,
                )
            answers.forEach { (status, refusal) ->
                server.fallback = { FakeServer.Reply(status, "") }
                val failure = assertFailsWith<ServiceException> { runBlocking { files.write("a.pdf", ByteArray(1)) } }
                assertEquals(refusal, failure.refusal, "$status")
                assertEquals(status == 401, failure.isRejectedKey, "$status")
            }
        }
    }

    @Test
    fun `fails when a redirect turns a delete into a download`() {
        FakeServer().use { server ->
            server.respond("/dav/a.pdf") { request ->
                if (request.method == "PROPFIND") {
                    FakeServer.Reply(207, file("/dav/a.pdf"))
                } else {
                    FakeServer.Reply(301, "", mapOf("Location" to "/elsewhere/a.pdf"))
                }
            }
            server.route("/elsewhere/a.pdf") { "%PDF" }

            assertFailsWith<ServiceException> {
                runBlocking { WebDav(server.url + "dav", "alice", "geheim", OkHttpClient()).delete("a.pdf") }
            }
            assertEquals(listOf("PROPFIND", "DELETE", "GET"), server.requests.map { it.method })
        }
    }

    private fun file(href: String) =
        """<d:multistatus xmlns:d="DAV:"><d:response><d:href>$href</d:href><d:propstat><d:prop><d:resourcetype/>
        </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>"""

    private fun millis(instant: String) = Instant.parse(instant).toEpochMilli()
}
