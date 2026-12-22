package net.ccbluex.documentmanager.paperless

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response

/** @agent claude-opus-5-6 */
internal class Dialect(token: String) : Interceptor {
    private val token = token.filter { it in '!'..'~' }

    @Volatile private var version = 10

    @Volatile private var release: Pair<Int, Int>? = null

    val hasVersions: Boolean
        get() = version >= 10

    val stampsBulkEdits: Boolean
        get() = release?.let { (major, minor) -> major > 3 || major == 3 && minor >= 6 } == true

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val spoken = version
        var response = chain.proceed(signed(request, spoken))
        if (response.code == 406 && spoken == 10) {
            response.close()
            version = 9
            response = chain.proceed(signed(request, 9))
        }
        response.header("X-Version")?.let { release = release(it) }
        if (response.request.method != request.method) {
            response.close()
            throw IOException("The server redirected the request elsewhere")
        }
        return response
    }

    private fun signed(request: Request, version: Int): Request =
        request
            .newBuilder()
            .header("Authorization", "Token $token")
            .header("Accept", "application/json; version=$version")
            .build()

    private fun release(text: String): Pair<Int, Int>? {
        val (major, minor) = text.split('.').map { it.toIntOrNull() }.takeIf { it.size >= 2 } ?: return null
        return if (major != null && minor != null) major to minor else null
    }
}
