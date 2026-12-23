package net.ccbluex.documentmanager.scan

import java.io.IOException
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.ccbluex.documentmanager.ServiceException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.w3c.dom.Element
import org.xml.sax.SAXException

/**
 * @agent claude-opus-5-5
 * @agent claude-opus-5-6
 */
public class Printer(public val name: String, address: String, private val client: OkHttpClient) {
    private val base = address.trimEnd('/') + "/"

    public suspend fun scan(): List<ByteArray> =
        withContext(Dispatchers.IO) {
            val (width, height) = platen()
            val job =
                fetch(post("ScanJobs", settings(width, height))).use { response ->
                    if (response.code != 201) throw failure(response)
                    response.header("Location")?.let(response.request.url::resolve)?.encodedPath?.trimEnd('/')
                        ?: throw failure(response)
                }
            val next =
                base.toHttpUrl().resolve("$job/NextDocument") ?: throw ServiceException(name, null, "Bad job address")
            val pages = mutableListOf<ByteArray>()
            var waits = 0
            var isDone = false
            while (!isDone) {
                fetch(Request.Builder().url(next).build()).use { response ->
                    when (response.code) {
                        200 -> pages += response.body.bytes()
                        404 -> isDone = true
                        503 -> if (waits++ < 60) delay(1000) else throw failure(response)
                        else -> throw failure(response)
                    }
                }
            }
            pages
        }

    private fun platen(): Pair<Int, Int> =
        fetch(Request.Builder().url(base + "ScannerCapabilities").build()).use { response ->
            if (!response.isSuccessful) throw failure(response)
            val document =
                try {
                    DocumentBuilderFactory.newInstance()
                        .apply { isNamespaceAware = true }
                        .newDocumentBuilder()
                        .parse(response.body.byteStream())
                } catch (e: SAXException) {
                    throw ServiceException(name, null, "Unreadable capabilities", e)
                }
            val caps = document.getElementsByTagNameNS(ESCL, "PlatenInputCaps").item(0) as? Element
            fun value(tag: String) =
                caps?.getElementsByTagNameNS(ESCL, tag)?.item(0)?.textContent?.trim()?.toIntOrNull()
            min(value("MaxWidth") ?: A4_WIDTH, A4_WIDTH) to min(value("MaxHeight") ?: A4_HEIGHT, A4_HEIGHT)
        }

    private fun post(path: String, xml: String) =
        Request.Builder().url(base + path).post(xml.toRequestBody("text/xml".toMediaType())).build()

    private fun fetch(request: Request): Response =
        try {
            client.newCall(request).execute()
        } catch (e: IOException) {
            throw ServiceException(name, null, e.message ?: e.javaClass.simpleName, e)
        }

    private fun failure(response: Response) = ServiceException(name, response.code, response.message)

    private fun settings(width: Int, height: Int) =
        """<?xml version="1.0" encoding="UTF-8"?>
<scan:ScanSettings xmlns:scan="$ESCL" xmlns:pwg="http://www.pwg.org/schemas/2010/12/sm">
  <pwg:Version>2.5</pwg:Version>
  <scan:Intent>Document</scan:Intent>
  <pwg:ScanRegions>
    <pwg:ScanRegion>
      <pwg:Height>$height</pwg:Height>
      <pwg:ContentRegionUnits>escl:ThreeHundredthsOfInches</pwg:ContentRegionUnits>
      <pwg:Width>$width</pwg:Width>
      <pwg:XOffset>0</pwg:XOffset>
      <pwg:YOffset>0</pwg:YOffset>
    </pwg:ScanRegion>
  </pwg:ScanRegions>
  <pwg:InputSource>Platen</pwg:InputSource>
  <scan:ColorMode>RGB24</scan:ColorMode>
  <scan:XResolution>300</scan:XResolution>
  <scan:YResolution>300</scan:YResolution>
  <pwg:DocumentFormat>image/jpeg</pwg:DocumentFormat>
  <scan:DocumentFormatExt>image/jpeg</scan:DocumentFormatExt>
</scan:ScanSettings>"""

    private companion object {
        const val ESCL = "http://schemas.hp.com/imaging/escl/2011/05/03"
        const val A4_WIDTH = 2480
        const val A4_HEIGHT = 3508
    }
}
