package net.ccbluex.documentmanager.webdav

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.file.DirectoryNotEmptyException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.UUID
import javax.xml.parsers.DocumentBuilder
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.parsers.ParserConfigurationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.Refusal
import net.ccbluex.documentmanager.ServiceException
import net.ccbluex.documentmanager.archive.Entry
import net.ccbluex.documentmanager.archive.Files
import net.ccbluex.documentmanager.webAddress
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.SAXException

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class WebDav(address: String, user: String, password: String, private val client: OkHttpClient) : Files {
    private val root = webAddress(address)
    private val credentials = Credentials.basic(user, password, Charsets.UTF_8)

    override val name: String = root.pathSegments.lastOrNull { it.isNotEmpty() } ?: root.host

    override suspend fun list(path: String): List<Entry> =
        propfind(path, url(root, path, isFolder = true), depth = 1).filter { it.isIn(path) }

    override suspend fun read(path: String): ByteArray = send(path, request(url(root, path), "GET")).body

    override suspend fun copy(path: String, to: File) {
        send(path, request(url(root, path), "GET"), to = to)
    }

    override suspend fun write(path: String, bytes: ByteArray): Unit = write(path, bytes.toRequestBody())

    override suspend fun write(path: String, from: File): Unit = write(path, from.asRequestBody())

    private suspend fun write(path: String, body: RequestBody) {
        val part = path.replace(Regex("[^/]+$"), ".${UUID.randomUUID()}.part")
        send(path, request(url(root, part), "PUT", body))
        try {
            rename(part, path, isFolder = false, overwrite = true)
        } catch (e: ServiceException) {
            if (e.status != null) send(part, request(url(root, part), "DELETE"), 404)
            throw e
        }
    }

    override suspend fun createFolder(path: String) {
        if (path.isEmpty()) return
        val request = request(url(root, path, isFolder = true), "MKCOL")
        if (send(path, request, 405, 409).code == 409) {
            createFolder(path.substringBeforeLast('/', ""))
            send(path, request, 405)
        }
    }

    override suspend fun move(from: String, to: String) {
        val entry =
            propfind(from, url(root, from), depth = 0).firstOrNull { it.path == from }
                ?: throw FileNotFoundException(from)
        rename(from, to, entry.isFolder, overwrite = false)
    }

    override suspend fun delete(path: String) {
        val entries = propfind(path, url(root, path), depth = 1)
        val entry = entries.firstOrNull { it.path == path } ?: throw FileNotFoundException(path)
        if (entries.any { it.isIn(path) }) throw DirectoryNotEmptyException(path)
        send(path, request(url(root, path, entry.isFolder), "DELETE"))
    }

    private suspend fun rename(from: String, to: String, isFolder: Boolean, overwrite: Boolean) {
        val request =
            request(url(root, from, isFolder), "MOVE")
                .header("Destination", url(root, to, isFolder).toString())
                .header("Overwrite", if (overwrite) "T" else "F")
        send(from, request)
    }

    private suspend fun propfind(path: String, url: HttpUrl, depth: Int): List<Entry> {
        val body =
            """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/>""" +
                """<d:getcontentlength/><d:getlastmodified/></d:prop></d:propfind>"""
        val request =
            request(url, "PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
                .header("Depth", "$depth")
        return entries(send(path, request).body, url, root)
    }

    private fun request(url: HttpUrl, method: String, body: RequestBody? = null): Request.Builder =
        Request.Builder().url(url).method(method, body).header("Authorization", credentials)

    private suspend fun send(path: String, request: Request.Builder, vararg accepted: Int, to: File? = null): Reply {
        val call = client.newCall(request.build())
        val reply =
            withContext(Dispatchers.IO) {
                try {
                    call.execute().use { response ->
                        val body =
                            if (to == null || !response.isSuccessful) {
                                response.body.bytes()
                            } else {
                                to.outputStream().use { response.body.byteStream().copyTo(it) }
                                ByteArray(0)
                            }
                        Reply(response.code, response.message, body, response.request.method)
                    }
                } catch (e: IOException) {
                    throw ServiceException(SERVICE, null, e.message ?: e.javaClass.simpleName, e)
                }
            }
        val isRedirected = reply.method != call.request().method
        if (!isRedirected && (reply.code in 200..299 || reply.code in accepted)) return reply
        throw when {
            isRedirected -> ServiceException(SERVICE, reply.code, "The server redirected the request elsewhere")
            reply.code == 404 -> FileNotFoundException(path)
            else -> {
                val message = reply.message.ifBlank { "HTTP ${reply.code}" }
                ServiceException(SERVICE, reply.code, message, refusal = Refusal.of(reply.code))
            }
        }
    }

    /** @agent claude-opus-5-5 */
    private class Reply(val code: Int, val message: String, val body: ByteArray, val method: String)

    private companion object {
        const val SERVICE = "WebDAV"
    }
}

/** @agent claude-opus-5-5 */
internal fun url(root: HttpUrl, path: String, isFolder: Boolean = false): HttpUrl {
    if (path.isEmpty()) return root
    val builder = root.newBuilder()
    for (segment in path.split('/')) {
        if (segment.isEmpty() || segment == "." || segment == "..") throw IOException("Bad path: $path")
        builder.addPathSegment(segment)
    }
    if (isFolder) builder.addPathSegment("")
    return builder.build()
}

/** @agent claude-opus-5-5 */
internal fun entries(multistatus: ByteArray, base: HttpUrl, root: HttpUrl): List<Entry> {
    val document =
        try {
            parser().parse(ByteArrayInputStream(multistatus))
        } catch (e: SAXException) {
            throw IOException("The folder listing can't be read", e)
        }
    val prefix = root.pathSegments.filter { it.isNotEmpty() }
    val responses = document.getElementsByTagNameNS(DAV, "response")
    return (0 until responses.length).mapNotNull { index ->
        val response = responses.item(index) as Element
        val segments = response.text("href")?.let(base::resolve)?.pathSegments?.filter { it.isNotEmpty() }
        if (segments == null || segments.take(prefix.size) != prefix || segments.any { '/' in it }) {
            return@mapNotNull null
        }
        val isFolder = response.getElementsByTagNameNS(DAV, "collection").length > 0
        Entry(
            path = segments.drop(prefix.size).joinToString("/"),
            size = if (isFolder) 0 else response.text("getcontentlength")?.toLongOrNull() ?: 0,
            modified = response.text("getlastmodified")?.let(::millis) ?: 0,
            isFolder = isFolder,
        )
    }
}

private const val DAV = "DAV:"

/** @agent claude-opus-5-5 */
private fun Entry.isIn(folder: String): Boolean = path != folder && path.substringBeforeLast('/', "") == folder

/** @agent claude-opus-5-5 */
private fun parser(): DocumentBuilder {
    val factory = DocumentBuilderFactory.newInstance()
    factory.isNamespaceAware = true
    try {
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    } catch (_: ParserConfigurationException) {}
    return factory.newDocumentBuilder()
}

/** @agent claude-opus-5-5 */
private fun Element.text(name: String): String? {
    val nodes = getElementsByTagNameNS(DAV, name)
    return (0 until nodes.length).map { nodes.item(it).textContent.trim() }.firstOrNull { it.isNotEmpty() }
}

/** @agent claude-opus-5-5 */
private fun millis(date: String): Long? =
    try {
        ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
